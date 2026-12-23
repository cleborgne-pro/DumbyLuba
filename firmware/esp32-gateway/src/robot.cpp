#include "robot_internal.h"

#include <sys/time.h>

#include <algorithm>

#include <esp_timer.h>

#include "journal.h"

// ESP-IDF configuration with the Bluetooth controller only (CONFIG_BT_CONTROLLER_ONLY, platformio.ini): NimBLE-Arduino
// brings its own host. The Arduino core then leaves out the "BLE library in use" flag that NimBLE-Arduino still sets at
// startup (esp32-hal-alloc-ble-mem.h), so it is defined here; with no Bluedroid or IDF NimBLE host the core releases no
// Bluetooth memory at boot whatever its value (initArduino).
#if defined(CONFIG_BT_CONTROLLER_ONLY)
extern "C" {
bool _bleLibraryInUse = true;
}
#endif

namespace robot {
namespace internal {

SemaphoreHandle_t mtx;
QueueHandle_t events;
TaskHandle_t task;
// Notifications and disconnections, handled on their own task (see notifyTask).
TaskHandle_t notifyTaskHandle;
// Long-lived workers of the autonomous tracking and their tasks, created at boot (gw_worker.h); never deleted.
gw::leg::Worker *legWorker = nullptr;
gw::leg::Worker *prepareWorker = nullptr;
TaskHandle_t legTaskHandle, prepareTaskHandle;
// Wakes the robot task. Not a task notification: NimBLE waits for its blocking calls (connect, write with response,
// RSSI, discovery) on the calling task's notification, so an xTaskNotifyGive from another task during one of them
// ended the wait early with a success code: on 2026-10-23 a pilot's SCAN during a connection attempt left the client
// "busy" for good (no more reconnection, every scan refused), and the same race could report an unconfirmed write.
SemaphoreHandle_t wakeSem;
PilotSink sink;
Preferences prefs;

NimBLEClient *client = nullptr;
NimBLERemoteCharacteristic *chrWrite = nullptr;

std::string address;
std::string name;
uint8_t addressType = 0xFF;  // unknown
std::map<std::string, uint8_t> seenTypes;

volatile uint32_t generation = 0;
bool ready = false;
bool connecting = false;
bool connectNow = false;
uint32_t lastAttemptMs = 0;
// Automatic attempts only while the gateway is in use and for 10 min after (another gateway may hold the robot).
gw::ReconnectPolicy reconnect(0);
bool retryPaused = false;
int mtu = 23;

gw::Blufi blufi;
gw::Safety safety;
gw::Commands commands;
std::deque<std::shared_ptr<Op>> queue;
std::shared_ptr<Op> current;
uint32_t inFlightSince = 0;

int pilot = -1;
bool pilotSynced = false;
uint32_t lastKeepalive = 0;
bool scanPending = false;
int scanRequester = -1;

// Autonomous tracking (gw_autonomy.h): robot observer fed by the notifications, own writes, own RSSI readings.
PilotSink legSink;
std::function<gw::proto::Health()> healthOf;
std::shared_ptr<gw::leg::RobotObserver> observer;
gw::leg::LegEnv::WrittenListener ownWritten;
int ownWriteFailedCode = 0;  // 0: none
bool ownWriteFailed = false;
int batchCounter = 0;
gw::leg::GatewayDetachment detachment;
int64_t ownRssiAt = 0;
std::unique_ptr<gw::leg::GatewayAutonomy> autonomy;

uint32_t stopAtMs = 0;
std::string stopOutcome;
std::string stopClock;
State stats;

void report(const std::string &text) { journal::console.printf("[robot] %s\n", text.c_str()); }

int64_t monotonicMs() { return esp_timer_get_time() / 1000; }

void toPilot(int session, uint8_t type, const gw::Bytes &payload) {
  if (session >= 0 && sink) sink(session, type, payload);
}

gw::Bytes text(const std::string &s) { return gw::Bytes(s.begin(), s.end()); }

uint64_t nowEpochMs() {
  struct timeval tv;
  gettimeofday(&tv, nullptr);
  if (tv.tv_sec > 1700000000) return (uint64_t)tv.tv_sec * 1000ULL + tv.tv_usec / 1000;
  return millis();
}

std::shared_ptr<gw::leg::RobotObserver> newObserver() {
  return std::make_shared<gw::leg::RobotObserver>(
      monotonicMs, [] { return (int64_t)nowEpochMs(); },
      [](const std::string &reason, const gw::leg::LegContact *contact) { urgentStop(reason, contact); });
}

std::string clockText() {
  time_t t = time(nullptr);
  if (t < 1700000000) return "T+" + std::to_string(millis() / 1000) + " s";
  struct tm local;
  localtime_r(&t, &local);
  // Not strftime: with the PSRAM cache workaround, IDF 5 links the newlib time functions into IRAM, and strftime alone
  // (about 3 KB) no longer fit there next to Wi-Fi and Bluetooth.
  char buf[16];
  snprintf(buf, sizeof(buf), "%02d:%02d:%02d", local.tm_hour, local.tm_min, local.tm_sec);
  return buf;
}

std::string upper(std::string s) {
  std::transform(s.begin(), s.end(), s.begin(), [](unsigned char c) { return (char)toupper(c); });
  return s;
}

void wake() {
  if (wakeSem) xSemaphoreGive(wakeSem);
}

void remember() {
  prefs.putString("addr", address.c_str());
  prefs.putString("name", name.c_str());
  prefs.putUChar("type", addressType);
}

// Response to the sender of [op]; only once.
void complete(const std::shared_ptr<Op> &op, int code, int rssi, int gattMs) {
  if (op->completed) return;
  op->completed = true;
  if (op->done) {
    op->done->code = code;
    xSemaphoreGive(op->done->sem);
  }
  if (op->owner < 0) {
    if (op->rssi) ownRssi(rssi, code);
    else if (!op->label.empty()) {
      if (code != 0) {
        if (!ownWriteFailed) ownWriteFailedCode = code;
        ownWriteFailed = true;
      } else if (op->last && ownWritten) {
        ownWritten(op->label, monotonicMs());
      }
    }
    return;
  }
  if (op->rssi) toPilot(op->owner, gw::proto::RSSI_RESULT, gw::proto::ints({rssi, code}));
  else toPilot(op->owner, gw::proto::WRITTEN, gw::proto::ints({code, gattMs}));
}

// Pending operations that can no longer get a response.
void failPending() {
  if (current) complete(current, -1);
  current.reset();
  for (auto &op : queue) complete(op, -1);
  queue.clear();
}

// Safety stop written by the gateway: blades OFF if they may spin, then zero speed, each frame confirmed (wire text).
std::string emergencyWrite(uint32_t gen) {
  // Let the current write finish: it sets the sequence and the blade state.
  const uint32_t deadline = millis() + ACK_TIMEOUT_MS;
  while (millis() < deadline) {
    {
      Lock l;
      if (!current || generation != gen) break;
    }
    delay(10);
  }
  std::vector<std::shared_ptr<Done>> pending;
  {
    Lock l;
    if (generation != gen || !ready) return gw::proto::wire::LINK_LOST_NO_STOP;
    if (current) {
      closeLink("write stuck");
      return gw::proto::wire::WRITE_STUCK;
    }
    std::vector<gw::Bytes> payloads;
    if (!safety.emergencyPayloads(nowEpochMs(), payloads)) {
      closeLink("fragmented message interrupted");
      return gw::proto::wire::MID_MESSAGE;
    }
    // Tracking writes still pending (setpoint, keep-alive blades ON...): removed, they would go after the stop.
    purgeOwnLocked();
    std::vector<std::shared_ptr<Op>> ops;
    for (auto &p : payloads)
      for (auto &f : gw::Blufi::fragment(p, mtu)) {
        auto op = std::make_shared<Op>();
        op->frame = f;
        op->done = std::make_shared<Done>();
        pending.push_back(op->done);
        ops.push_back(op);
      }
    queue.insert(queue.begin(), ops.begin(), ops.end());
  }
  wake();
  for (auto &d : pending) {
    if (xSemaphoreTake(d->sem, pdMS_TO_TICKS(ACK_TIMEOUT_MS * 2)) != pdTRUE)
      return gw::proto::wire::stopNotConfirmed(-1);
    if (d->code != 0) return gw::proto::wire::stopNotConfirmed(d->code);
  }
  return gw::proto::wire::stopWritten(pending.size());
}

std::string unplug(int old, bool emergency) {
  uint32_t gen;
  {
    Lock l;
    if (pilot != old) return "";
    pilot = -1;
    reconnect.used(millis());  // 10 min of automatic retries from the pilot's departure
    for (auto it = queue.begin(); it != queue.end();) {
      if ((*it)->owner == old) it = queue.erase(it);
      else ++it;
    }
    if (current && current->owner == old) current->owner = -1;  // the response no longer has a recipient
    if (!emergency) return "";
    if (!ready) return gw::proto::wire::NO_ROBOT_NO_STOP;
    gen = generation;
  }
  return emergencyWrite(gen);
}

namespace {

// Notifications (robot telemetry) and disconnections, on their own task: the robot task spends most of a route
// tracking blocked in GATT writes with response (one to two connection intervals each, several per 200 ms tick), and
// handled there the telemetry reached the tracking up to a few hundred ms late, stamped with the time it was
// handled: the dead reckoning then predicted from a wrong fix time and the setpoints jerked (field test of
// 2026-10-25). The Android gateway handles a notification as soon as it arrives, whatever write is in flight.
void notifyTask(void *) {
  for (;;) {
    Event e;
    if (xQueueReceive(events, &e, portMAX_DELAY) != pdTRUE) continue;
    // Link being set up (subscription done, link not ready yet): handled once ready, as when the robot task did it
    // after connectRobot().
    for (;;) {
      {
        Lock l;
        if (!(connecting && e.generation == generation)) break;
      }
      vTaskDelay(pdMS_TO_TICKS(10));
    }
    handleEvent(e);
  }
}

void loopTask(void *) {
  for (;;) {
    bool pending;
    {
      Lock l;
      pending = ready && !current && !queue.empty();
    }
    // Next write at once when some are queued (the wake-up may have been consumed by the previous one): an idle wait
    // of up to 20 ms between two queued writes delayed the setpoints.
    if (!pending) xSemaphoreTake(wakeSem, pdMS_TO_TICKS(20));

    bool scanNow;
    {
      Lock l;
      scanNow = scanPending && !connecting;
    }
    if (scanNow) doScan();

    // Outside the robot lock: the autonomy takes its own lock and calls the robot under it.
    const bool tracking = autonomy && autonomy->running();
    const uint32_t now = millis();
    uint32_t gen = 0;
    std::string addr;
    uint8_t type = 0xFF;
    bool startConnect = false;
    {
      Lock l;
      const bool inUse = pilot >= 0 || tracking;
      const bool retryAllowed = reconnect.mayRetry(now, inUse);
      if (!address.empty() && !ready && !connecting && reconnect.pausedNow(now, inUse))
        report("automatic reconnection paused: gateway unused for 10 min (robot left to the device using it; resumes when a pilot connects)");
      retryPaused = !address.empty() && !ready && !connecting && !retryAllowed;
      if (!address.empty() && !ready && !connecting && !scanPending && retryAllowed && (connectNow || now - lastAttemptMs >= RETRY_MS)) {
        connectNow = false;
        connecting = true;
        lastAttemptMs = now;
        gen = ++generation;
        observer = newObserver();
        addr = address;
        type = addressType;
        startConnect = true;
        if (pilot >= 0) toPilot(pilot, gw::proto::DISCOVERING);
      }
    }
    if (startConnect) {
      connectRobot(gen, addr, type);
      continue;
    }

    std::shared_ptr<Op> op;
    {
      Lock l;
      if (ready && !current && !queue.empty()) {
        op = queue.front();
        queue.pop_front();
        if (!op->rssi) op->frame = blufi.forWrite(op->frame);  // sequence assigned at write time
        current = op;
        inFlightSince = millis();
        gen = generation;
      } else if (ready && observer && observer->active.load() && monotonicMs() - ownRssiAt >= gw::leg::GatewayDetachment::READ_PERIOD_MS &&
                 std::none_of(queue.begin(), queue.end(), [](const std::shared_ptr<Op> &o) { return o->rssi && o->owner < 0; }) &&
                 !(current && current->rssi && current->owner < 0)) {
        // Route tracking: own Bluetooth signal read every second, to notice a gateway fallen off the robot.
        ownRssiAt = monotonicMs();
        auto reading = std::make_shared<Op>();
        reading->rssi = true;
        queue.push_back(reading);
        wake();
      } else if (ready && pilot < 0 && queue.empty() && !current && now - lastKeepalive >= KEEPALIVE_MS) {
        lastKeepalive = now;
        for (auto &f : gw::Blufi::fragment(commands.sync(nowEpochMs()), mtu)) {
          auto keep = std::make_shared<Op>();
          keep->frame = f;
          queue.push_back(keep);
        }
      }
    }
    if (op) execute(op, gen);
  }
}

std::string attachLocked(int session, const std::string &requestedAddress, const std::string &requestedName) {
  Lock l;
  const std::string addr = upper(requestedAddress);
  if (pilot >= 0) return gw::proto::BUSY;
  if (!address.empty() && address != addr && (ready || connecting))
    return gw::proto::wire::holdsAnotherRobot(name.empty() ? address : name);
  pilot = session;
  pilotSynced = false;
  reconnect.used(millis());
  retryPaused = false;
  connect(addr, requestedName);
  // Safety stop written while the pilot was away: tell it (it reported the stop as "not guaranteed").
  if (!stopOutcome.empty()) {
    if (millis() - stopAtMs <= STOP_REPORT_MS) {
      const std::string event = std::string(gw::proto::EMERGENCY_STOP_EVENT) + "\n" + stopOutcome + " (" + stopClock + ")";
      toPilot(session, gw::proto::EVENT, text(event));
    }
    stopOutcome.clear();
  }
  if (ready) toPilot(session, gw::proto::READY, gw::proto::ints({mtu}));
  else if (connecting) toPilot(session, gw::proto::DISCOVERING);  // otherwise sent when the connection starts
  report("pilot attached (session " + std::to_string(session) + ")");
  return "";
}

}  // namespace
}  // namespace internal

using namespace internal;

void begin(PilotSink s, PilotSink leg, std::function<gw::proto::Health()> health) {
  sink = s;
  legSink = leg;
  healthOf = health;
  mtx = xSemaphoreCreateRecursiveMutex();
  wakeSem = xSemaphoreCreateBinary();
  initBleWriteSync();
  events = xQueueCreate(64, sizeof(Event));
  prefs.begin("robot", false);
  address = prefs.getString("addr", "").c_str();
  name = prefs.getString("name", "").c_str();
  addressType = prefs.getUChar("type", 0xFF);
  reconnect.used(millis());
  NimBLEDevice::init("");
  NimBLEDevice::setMTU(517);
  client = NimBLEDevice::createClient();
  client->setClientCallbacks(&clientCallbacksInstance(), false);
  // NimBLE 2.5 retries a failed connection establishment (0x3E) twice by default; the gateway keeps its own pace (other
  // address type, then a new attempt 10 s later), as with NimBLE 1.4.
  client->setConnectRetries(0);
  if (!address.empty()) {
    connectNow = true;
    report("retained robot: " + (name.empty() ? address : name) + ", automatic connection");
  }
  observer = newObserver();
  startAutonomy();
  // Above the robot and tracking tasks (priority 3): a notification is handled within a tick of its arrival.
  xTaskCreatePinnedToCore(notifyTask, "robot-notify", 8192, nullptr, 4, &notifyTaskHandle, 1);
  xTaskCreatePinnedToCore(loopTask, "robot", 8192, nullptr, 3, &task, 1);
}

TaskStats taskStats() {
  TaskStats t;
  auto freeOf = [](TaskHandle_t h) { return h ? (int)uxTaskGetStackHighWaterMark(h) : -1; };
  t.robotStackFree = freeOf(task);
  t.notifyStackFree = freeOf(notifyTaskHandle);
  t.legStackFree = freeOf(legTaskHandle);
  t.prepareStackFree = freeOf(prepareTaskHandle);
  t.legsRun = legWorker ? (uint32_t)legWorker->completed() : 0;
  return t;
}

State state() {
  Lock l;
  State s = stats;
  s.address = address;
  s.name = name;
  s.connecting = connecting;
  s.ready = ready;
  s.retryPaused = retryPaused;
  s.mtu = mtu;
  s.pilot = pilot;
  s.lastStop = stopOutcome.empty() ? "" : stopOutcome + " (" + stopClock + ")";
  return s;
}

std::string attach(int session, const std::string &requestedAddress, const std::string &requestedName) {
  const std::string refused = attachLocked(session, requestedAddress, requestedName);
  // Outside the lock: autonomous tracking immediately hands its state to the pilot.
  if (refused.empty() && autonomy)
    autonomy->pilotAttached([session](int type, const gw::Bytes &payload) {
      if (legSink) legSink(session, (uint8_t)type, payload);
    });
  return refused;
}

void write(int session, const gw::Bytes &frame) {
  // A pilot writing during autonomous tracking takes control back: tracking stops (robot stopped) first.
  if (autonomy && autonomy->running()) autonomy->abort(0, "Écriture du pilote pendant le suivi autonome");
  Lock l;
  if (pilot != session || !ready) {
    toPilot(session, gw::proto::WRITTEN, gw::proto::ints({-1, 0}));
    return;
  }
  auto op = std::make_shared<Op>();
  op->frame = frame;
  op->owner = session;
  queue.push_back(op);
  wake();
}

void readRssi(int session) {
  Lock l;
  if (pilot != session || !ready) {
    toPilot(session, gw::proto::RSSI_RESULT, gw::proto::ints({0, -1}));
    return;
  }
  auto op = std::make_shared<Op>();
  op->rssi = true;
  op->owner = session;
  queue.push_back(op);
  wake();
}

void scan(int session) {
  Lock l;
  // Robot already held by the gateway: it no longer advertises, report it directly.
  if (ready) {
    toPilot(session, gw::proto::SCAN_RESULT, gw::proto::scanResult(name.empty() ? "Luba" : name, address, 0));
    toPilot(session, gw::proto::SCAN_END);
    return;
  }
  if (scanPending) return;  // the running scan will send the end of scan
  scanPending = true;
  scanRequester = session;
  // The Bluetooth stack cannot scan while it tries to connect (up to 2 x 10 s towards a retained robot that is off
  // or out of range), and the app waits 12 s for the end of the scan: the attempt yields, as the Android gateway
  // scans alongside it. The cancelled attempt ends as "not answered" and is retried after the scan.
  if (connecting && ble_gap_conn_active()) {
    report("scan requested: connection attempt cancelled");
    ble_gap_conn_cancel();
  }
  wake();
}

std::string release(bool) {
  // Closing the link would leave a route followed without the pilot unable to write its safety stop.
  if (autonomy && autonomy->running()) return "Autonomous tracking in progress: stop it first";
  Lock l;
  if (pilot >= 0) return "A pilot phone is connected: stop it first";
  closeLink("robot released");
  address.clear();
  name.clear();
  addressType = 0xFF;
  prefs.remove("addr");
  prefs.remove("name");
  prefs.remove("type");
  report("robot released: no more automatic reconnection");
  return "";
}

void watchdog() {
  Lock l;
  if (current && millis() - inFlightSince > ACK_TIMEOUT_MS * 2) drop(gw::proto::wire::GATT_NOT_ANSWERED);
}

}  // namespace robot
