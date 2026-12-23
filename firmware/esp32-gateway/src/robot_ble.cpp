#include "robot_internal.h"

namespace robot::internal {

const NimBLEUUID SERVICE_UUID((uint16_t)0xFFFF);
const NimBLEUUID WRITE_UUID((uint16_t)0xFF01);
const NimBLEUUID NOTIFY_UUID((uint16_t)0xFF02);

namespace {

class ClientCallbacks : public NimBLEClientCallbacks {
  void onDisconnect(NimBLEClient *, int) override {
    Event e{EV_DISCONNECT, generation, nullptr};
    xQueueSend(events, &e, 0);
  }
};
ClientCallbacks clientCallbacks;

void onNotify(NimBLERemoteCharacteristic *, uint8_t *data, size_t size, bool) {
  Event e{EV_NOTIFY, generation, new gw::Bytes(data, data + size)};
  if (xQueueSend(events, &e, 0) != pdTRUE) delete e.data;
}

void fail(uint32_t gen, const std::string &reason) {
  if (client->isConnected()) client->disconnect();
  Lock l;
  if (gen != generation) return;
  connecting = false;
  lastAttemptMs = millis();
  report("failure: " + reason);
  if (pilot >= 0) toPilot(pilot, gw::proto::FAILURE, text(reason));
}

// Outcome of a write with response. NOT_SENT: refused before it left (no characteristic, ble_gattc_write_flat's own
// return code), the frame never reached the robot and its BluFi number is given back. FAILED: answered with an error,
// timed out or link lost; whether the robot took the frame is unknown, the number stays used (to be measured on the
// robot, audit of 2026-11-11, item 2).
enum class WriteResult { OK, NOT_SENT, FAILED };

// One write in flight at a time (robot task): its completion, matched by [token] so that a late callback of a write
// already given up is ignored.
struct WriteWait {
  SemaphoreHandle_t done = nullptr;
  volatile uint32_t token = 0;
  volatile int status = 0;
};
WriteWait writeWait;
// Longer than the ATT timeout (30 s), after which the host ends the procedure itself.
constexpr uint32_t WRITE_WAIT_MS = 35000;

int onFrameWritten(uint16_t, const ble_gatt_error *error, ble_gatt_attr *, void *arg) {
  if ((uint32_t)(uintptr_t)arg != writeWait.token) return 0;
  writeWait.status = error ? error->status : 0;
  xSemaphoreGive(writeWait.done);
  return 0;
}

// Write with response through the NimBLE host: writeValue() only says whether it succeeded, not whether the frame
// left. A frame longer than one ATT write (never built by Blufi::fragment) goes through writeValue() as before.
WriteResult writeFrame(NimBLERemoteCharacteristic *w, const gw::Bytes &frame) {
  if (!w) return WriteResult::NOT_SENT;
  if (frame.size() > (size_t)client->getMTU() - 3)
    return w->writeValue(frame.data(), frame.size(), true) ? WriteResult::OK : WriteResult::FAILED;
  const uint32_t token = writeWait.token + 1;
  writeWait.token = token;
  xSemaphoreTake(writeWait.done, 0);  // a give left by a callback of an earlier token
  const int rc = ble_gattc_write_flat(client->getConnHandle(), w->getHandle(), frame.data(), frame.size(), onFrameWritten,
                                      (void *)(uintptr_t)token);
  if (rc != 0) return WriteResult::NOT_SENT;
  if (xSemaphoreTake(writeWait.done, pdMS_TO_TICKS(WRITE_WAIT_MS)) != pdTRUE) {
    writeWait.token = token + 1;  // a late callback is ignored
    return WriteResult::FAILED;
  }
  const int status = writeWait.status;
  return status == 0 || status == BLE_HS_EDONE ? WriteResult::OK : WriteResult::FAILED;
}

}  // namespace

void initBleWriteSync() { writeWait.done = xSemaphoreCreateBinary(); }

NimBLEClientCallbacks &clientCallbacksInstance() { return clientCallbacks; }

// Under lock. Closes the link (the robot task will retry if a robot is retained).
void closeLink(const char *reason) {
  if (!ready && !connecting) return;
  generation++;
  ready = false;
  connecting = false;
  chrWrite = nullptr;
  failPending();
  if (client && client->isConnected()) client->disconnect();
  report(std::string("link closed: ") + reason);
}

// Under lock. Link abandoned by the gateway: pilot notified as for a Bluetooth loss.
void drop(const char *reason) {
  const int p = pilot;
  closeLink(reason);
  lastAttemptMs = millis();
  if (p >= 0) {
    gw::Bytes payload = gw::proto::ints({GATT_TIMEOUT});
    gw::Bytes r = text(reason);
    payload.insert(payload.end(), r.begin(), r.end());
    toPilot(p, gw::proto::LOST, payload);
  }
}

// Under lock. Retains [addr] and requests the connection.
void connect(const std::string &addr, const std::string &nm) {
  if (!address.empty() && address != addr) {
    closeLink("another robot selected");
    name.clear();
  }
  const bool changed = address != addr || (!nm.empty() && nm != name);
  address = addr;
  if (!nm.empty()) name = nm;
  auto seen = seenTypes.find(addr);
  if (seen != seenTypes.end()) addressType = seen->second;
  else if (changed) addressType = 0xFF;
  if (changed) remember();
  if (!ready && !connecting) connectNow = true;
  wake();
}

void handleEvent(const Event &e) {
  Lock l;
  if (e.kind == EV_NOTIFY) {
    std::unique_ptr<gw::Bytes> data(e.data);
    if (e.generation != generation || !ready) return;
    const bool boundary = !safety.incomingAssembling();
    safety.notified(*data);
    stats.notifications++;
    stats.lastNotifyMs = millis();
    if (pilot >= 0) {
      if (!pilotSynced && boundary) pilotSynced = true;
      if (pilotSynced) toPilot(pilot, gw::proto::NOTIFY, *data);
    }
    return;
  }
  // Disconnection reported by the Bluetooth stack.
  if (e.generation != generation || connecting || !ready) return;
  const int p = pilot;
  // Link lost during a route while the signal was already falling and the robot moving away: gateway fallen off.
  if (observer && observer->active.load())
    if (auto verdict = detachment.linkLost(freshPosition())) report("gateway lost: " + verdict->text());
  report("Bluetooth link lost: retrying in 10 s");
  generation++;
  ready = false;
  chrWrite = nullptr;
  failPending();
  lastAttemptMs = millis();
  if (p >= 0) {
    gw::Bytes payload = gw::proto::ints({GATT_TIMEOUT});
    gw::Bytes r = text(gw::proto::wire::BLE_LOST);
    payload.insert(payload.end(), r.begin(), r.end());
    toPilot(p, gw::proto::LOST, payload);
  }
}

// Connection, discovery, FF02 subscription; outside the lock (blocking calls).
void connectRobot(uint32_t gen, std::string addr, uint8_t type) {
  report("Bluetooth connection to " + addr + "…");
  client->setConnectTimeout(10000);  // ms (NimBLE 2.x; seconds in 1.x)
  // Connection interval 15-30 ms (NimBLE default 30-50 ms, kept when the robot asks for an update): a GATT write with
  // response takes one to two intervals, and Wi-Fi coexistence makes the ESP32 skip some connection events; a short
  // interval keeps the tracking setpoints (5/s, plus error queries, blade keep-alives and RSSI reads) from queueing.
  // Supervision timeout unchanged (2.56 s). Initiator scan at half duty (10 ms every 20 ms instead of continuous):
  // reconnection attempts towards a robot that is off last up to 2 x 10 s every 10 s and starved the Wi-Fi.
  client->setConnectionParams(CONN_INTERVAL_MIN, CONN_INTERVAL_MAX, 0, CONN_SUPERVISION_TIMEOUT, CONNECT_SCAN_INTERVAL, CONNECT_SCAN_WINDOW);
  bool ok = false;
  uint8_t usedType = type;
  const uint8_t tries[2] = {type == 0xFF ? (uint8_t)BLE_ADDR_PUBLIC : type,
                            (uint8_t)(type == 0xFF ? BLE_ADDR_RANDOM : 0xFF)};
  for (uint8_t t : tries) {
    if (t == 0xFF) continue;
    {
      Lock l;
      if (scanPending) break;  // a pilot is searching: the scan goes first, the attempt resumes 10 s later
    }
    usedType = t;
    ok = client->connect(NimBLEAddress(addr, t), true);
    if (ok) break;
  }
  {
    Lock l;
    if (gen != generation) {
      if (client->isConnected()) client->disconnect();
      return;
    }
  }
  if (!ok) {
    Lock l;
    connecting = false;
    lastAttemptMs = millis();
    report("robot unreachable (off, out of range or held by another device)");
    if (pilot >= 0) {
      gw::Bytes payload = gw::proto::ints({GATT_TIMEOUT});
      gw::Bytes r = text(gw::proto::wire::CONNECTION_NOT_ANSWERED);
      payload.insert(payload.end(), r.begin(), r.end());
      toPilot(pilot, gw::proto::LOST, payload);
    }
    return;
  }
  NimBLERemoteService *service = client->getService(SERVICE_UUID);
  if (!service) return fail(gen, gw::proto::wire::SERVICE_MISSING);
  NimBLERemoteCharacteristic *w = service->getCharacteristic(WRITE_UUID);
  if (!w) return fail(gen, gw::proto::wire::WRITE_CHAR_MISSING);
  if (!w->canWrite()) return fail(gen, gw::proto::wire::WRITE_UNAVAILABLE);
  NimBLERemoteCharacteristic *n = service->getCharacteristic(NOTIFY_UUID);
  if (!n) return fail(gen, gw::proto::wire::NOTIFY_CHAR_MISSING);
  if (!n->canNotify()) return fail(gen, gw::proto::wire::NOTIFY_UNAVAILABLE);
  if (!n->subscribe(true, onNotify, true)) return fail(gen, gw::proto::wire::SUBSCRIBE_REFUSED);
  const int negotiated = client->getMTU();

  Lock l;
  if (gen != generation) {
    client->disconnect();
    return;
  }
  if (addressType != usedType) {
    addressType = usedType;
    remember();
  }
  connecting = false;
  ready = true;
  mtu = negotiated > 0 ? negotiated : 23;
  chrWrite = w;
  blufi = gw::Blufi();
  safety = gw::Safety();
  {
    auto fresh = observer;
    safety.onMessage = [fresh](const gw::Bytes &message) {
      if (fresh) fresh->accept(message.data(), message.size());
    };
  }
  ownWriteFailed = false;
  queue.clear();
  lastKeepalive = millis();
  stats.connectedSinceMs = millis();
  report("robot " + (name.empty() ? address : name) + " connected (MTU " + std::to_string(mtu) + ")");
  if (pilot >= 0) toPilot(pilot, gw::proto::READY, gw::proto::ints({mtu}));
}

void doScan() {
  int requester;
  {
    Lock l;
    requester = scanRequester;
  }
  NimBLEScan *scan = NimBLEDevice::getScan();
  scan->setActiveScan(true);
  scan->setInterval(100);
  scan->setWindow(80);
  // Non-blocking start so that a refused scan is told to the pilot (FAILURE with the reason, as the Android
  // gateway does) instead of an empty list.
  const bool started = scan->start(SCAN_MS, false);
  if (started) {
    const uint32_t deadline = millis() + SCAN_MS + 2000;
    while (scan->isScanning() && millis() < deadline) delay(50);
    if (scan->isScanning()) scan->stop();
  }
  Lock l;
  if (!started) {
    scanPending = false;
    report("Bluetooth scan refused by the stack");
    toPilot(requester, gw::proto::FAILURE, text(gw::proto::wire::SCANNER_UNAVAILABLE));
    return;
  }
  const NimBLEScanResults results = scan->getResults();
  for (const NimBLEAdvertisedDevice *d : results) {
    if (!d->haveName() || !gw::proto::isMower(d->getName())) continue;
    const std::string addr = upper(d->getAddress().toString());
    seenTypes[addr] = d->getAddress().getType();
    toPilot(requester, gw::proto::SCAN_RESULT, gw::proto::scanResult(d->getName(), addr, d->getRSSI()));
  }
  scan->clearResults();
  scanPending = false;
  toPilot(requester, gw::proto::SCAN_END);
}

void execute(const std::shared_ptr<Op> &op, uint32_t gen) {
  const uint32_t t0 = millis();
  bool ok;
  bool notSent = false;
  int rssi = 0;
  NimBLERemoteCharacteristic *w;
  {
    Lock l;
    w = chrWrite;
  }
  if (op->rssi) {
    rssi = client->getRssi();
    ok = rssi != 0;
  } else {
    const WriteResult result = writeFrame(w, op->frame);
    ok = result == WriteResult::OK;
    notSent = result == WriteResult::NOT_SENT;
  }
  Lock l;
  if (current == op) current.reset();
  if (op->completed || gen != generation) return;
  // Not sent: the next frame takes its number (only here, while it is still the last one numbered on this link).
  if (notSent) blufi.withdraw();
  if (ok && !op->rssi) {
    safety.written(op->frame);
    stats.writes++;
  }
  if (op->rssi && ok) stats.rssi = rssi;
  complete(op, ok ? 0 : (op->rssi ? -1 : GATT_ERROR), rssi, (int)(millis() - t0));
}

}  // namespace robot::internal
