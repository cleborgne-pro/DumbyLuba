#include "robot_internal.h"

#include <algorithm>
#include <cmath>

#include <esp_heap_caps.h>

#include "gw_nav_safety.h"
#include "journal.h"

namespace robot {
namespace internal {
namespace {

int currentBatch() { return current && !current->rssi ? current->batch : 0; }

// Writes a tracking command: contiguous frames of one batch, the latest motion setpoint replaces the pending ones.
void submitOwn(const gw::Bytes &payload, const std::string &label) {
  Lock l;
  if (!ready || !chrWrite) return;
  const auto setpoint = gw::leg::MotionSetpoints::of(payload);
  if (setpoint && observer) observer->commanded(setpoint->linear);
  if (setpoint) {
    // MotionSetpoints.coalesce: the pending non-zero setpoints (whole messages, not the one being written) are dropped.
    const int keep = currentBatch();
    std::vector<int> stale;
    for (auto &op : queue)
      if (op->setpoint && own(*op) && !(keep != 0 && op->batch == keep)) stale.push_back(op->batch);
    queue.erase(std::remove_if(queue.begin(), queue.end(),
                               [&](const std::shared_ptr<Op> &op) {
                                 return op->batch != 0 && std::find(stale.begin(), stale.end(), op->batch) != stale.end();
                               }),
                queue.end());
  }
  const int batch = ++batchCounter;
  const auto frames = gw::Blufi::fragment(payload, mtu);
  for (size_t i = 0; i < frames.size(); i++) {
    auto op = std::make_shared<Op>();
    op->frame = frames[i];
    op->label = label;
    op->batch = batch;
    op->last = i + 1 == frames.size();
    op->setpoint = setpoint && (setpoint->linear != 0 || setpoint->angular != 0);
    queue.push_back(op);
  }
  wake();
}

// Reason why the robot link cannot be used for autonomous tracking (wire text, French), or none.
gw::leg::Opt<std::string> linkProblemLocked() {
  if (!ready || !chrWrite) return std::string("BLE interrompu : liaison Bluetooth du robot fermée");
  if (ownWriteFailed) return "BLE interrompu : écriture refusée par le robot (code " + std::to_string(ownWriteFailedCode) + ")";
  if (current && millis() - inFlightSince >= ACK_TIMEOUT_MS * 2)
    return gw::leg::fmt("BLE interrompu : écriture sans confirmation du robot depuis %.1f s", (millis() - inFlightSince) / 1000.0);
  if (queue.size() > 4) return "BLE interrompu : file d'écriture saturée (" + std::to_string(queue.size()) + " trames en attente)";
  return std::nullopt;
}

// Writes [payloads] at the end of the queue and waits for their GATT confirmation; failure reason (French), or empty.
std::string writeConfirmed(const std::vector<gw::Bytes> &payloads) {
  std::vector<std::shared_ptr<Done>> pending;
  {
    Lock l;
    if (!ready || !chrWrite) return "robot non connecté";
    if (safety.midMessage()) return "message BluFi en cours d'écriture";
    for (auto &p : payloads)
      for (auto &f : gw::Blufi::fragment(p, mtu)) {
        auto op = std::make_shared<Op>();
        op->frame = f;
        op->done = std::make_shared<Done>();
        pending.push_back(op->done);
        queue.push_back(op);
      }
  }
  wake();
  for (auto &d : pending) {
    if (xSemaphoreTake(d->sem, pdMS_TO_TICKS(ACK_TIMEOUT_MS * 2)) != pdTRUE) return "écriture non confirmée (délai dépassé)";
    if (d->code != 0) return "écriture non confirmée (" + std::to_string(d->code) + ")";
  }
  return "";
}

gw::leg::RobotView currentView() {
  Lock l;
  return observer ? observer->view() : gw::leg::RobotView();
}

// Docking without a pilot (OrphanDock): blades OFF and exit from manual mode (the official return is ignored in state
// 20), zero speed, then the official Mammotion return; the firmware docks by itself. Wire text (French).
std::string dockAlone(const gw::leg::Point &approach) {
  namespace od = gw::leg::orphan_dock;
  if (auto r = od::refusal(currentView(), monotonicMs(), approach)) return "accostage non demandé : " + *r;
  gw::Commands c;
  const auto height = currentView().telemetry.bladeHeightMm;
  const int mm = gw::leg::CutHeightRange::ANY.clamp(height ? *height : 60);
  std::string failure = writeConfirmed({c.reports(true, nowEpochMs(), 200), c.manualMow(0, 0, mm, nowEpochMs())});
  if (!failure.empty()) return "accostage non demandé : lames OFF " + failure;
  const int64_t deadline = monotonicMs() + 4000;
  while (currentView().telemetry.robotState == gw::leg::Opt<int>(20) && monotonicMs() < deadline) delay(200);
  if (currentView().telemetry.robotState == gw::leg::Opt<int>(20)) return "accostage non demandé : mode manuel non quitté";
  if (auto r = od::refusal(currentView(), monotonicMs(), approach)) return "accostage non demandé : " + *r;
  failure = writeConfirmed({c.stop(nowEpochMs()), c.returnToDock(nowEpochMs())});
  if (!failure.empty()) return "accostage non confirmé : " + failure;
  const auto t = currentView().telemetry;
  const gw::leg::Point at(t.x ? *t.x : approach.x, t.y ? *t.y : approach.y);
  return std::string(od::RESULT_PREFIX) + gw::leg::fmt(" (pilote absent), à %.0f cm du point d'approche", at.distance(approach) * 100);
}

// The robot as seen by autonomous tracking: observer telemetry, writes through the gateway GATT queue.
class EspLegEnv : public gw::leg::LegEnv {
 public:
  explicit EspLegEnv(gw::leg::LegHooks &hooks) : hooks_(hooks) {}
  void event(const std::string &k, const std::string &t, const gw::leg::frames::Fields &f) override { hooks_.event(k, t, f); }
  void progress(const gw::leg::LegProgress &p) override { hooks_.progress(p); }
  void sample(const gw::leg::SignalSample &s) override { hooks_.sample(s); }
  std::vector<gw::leg::LegObstacle> obstacles() override { return hooks_.obstacles(); }
  int64_t now() override { return monotonicMs(); }
  int64_t wall() override { return (int64_t)nowEpochMs(); }
  gw::leg::RobotView view() override { return currentView(); }
  bool linkHealthy() override { return !linkProblem(); }
  gw::leg::Opt<std::string> linkProblem() override {
    gw::leg::Opt<std::string> problem;
    {
      Lock l;
      problem = linkProblemLocked();
    }
    if (!problem) return std::nullopt;
    // Link lost because the gateway fell off: the reason says so (with where to find it).
    if (auto d = detached()) return d;
    return problem;
  }
  gw::leg::Opt<std::string> hostFailure() override {
    if (auto d = detached()) return d;
    std::shared_ptr<gw::leg::RobotObserver> o;
    {
      Lock l;
      o = observer;
    }
    return o ? o->failure() : gw::leg::Opt<std::string>();
  }
  gw::leg::Opt<gw::leg::LegContact> contact() override {
    Lock l;
    return observer ? observer->contact() : gw::leg::Opt<gw::leg::LegContact>();
  }
  void armBypass(bool armed) override {
    Lock l;
    if (observer) observer->bypassArmed = armed;
  }
  void send(const gw::Bytes &payload, const std::string &label) override { submitOwn(payload, label); }
  void purge() override {
    Lock l;
    purgeOwnLocked();
  }
  void onWritten(WrittenListener listener) override {
    Lock l;  // the listener is called under this lock: once replaced, it is never called again
    ownWritten = std::move(listener);
  }
  void delay(int64_t ms) override { vTaskDelay(pdMS_TO_TICKS(ms > 0 ? ms : 0)); }
  void confirmedHeading(gw::leg::Opt<double> heading) override {
    Lock l;
    if (observer) observer->setConfirmedHeading(heading);
  }

 private:
  // Gateway fallen off the robot: stop reason, announced once to the pilot with the position (outside the robot lock).
  gw::leg::Opt<std::string> detached() {
    gw::leg::Opt<gw::leg::GatewayDetachment::Verdict> verdict;
    {
      Lock l;
      verdict = detachment.verdict();
    }
    if (!verdict) return std::nullopt;
    if (!announced_) {
      announced_ = true;
      hooks_.event(gw::leg::GatewayDetachment::EVENT, verdict->text(), verdict->fields());
    }
    return verdict->text();
  }
  gw::leg::LegHooks &hooks_;
  bool announced_ = false;
};

class EspLegHost : public gw::leg::LegHost {
 public:
  std::unique_ptr<gw::leg::LegEnv> env(gw::leg::LegHooks &hooks) override {
    {
      Lock l;
      if (observer) {
        observer->clearFailure();
        observer->active = true;
      }
      ownWriteFailed = false;
      detachment.rearm();
    }
    return std::unique_ptr<gw::leg::LegEnv>(new EspLegEnv(hooks));
  }
  std::string emergencyStop() override {
    uint32_t gen;
    bool connected;
    {
      Lock l;
      connected = ready;
      gen = generation;
    }
    const std::string outcome = connected ? emergencyWrite(gen) : std::string(gw::proto::wire::NO_ROBOT_NO_STOP);
    Lock l;
    if (observer) observer->active = false;
    return outcome;
  }
  std::string nativeDock(const gw::leg::Point &approach) override { return dockAlone(approach); }
  gw::leg::Opt<std::string> refusal() override {
    Lock l;
    if (!ready || !chrWrite) return std::string("Robot non connecté en Bluetooth sur la passerelle");
    // Read-only models never get an autonomous leg; an unknown name is left to the pilot.
    if (!name.empty() && !gw::leg::ModelSupport::motionValidated(name)) return std::string("Modèle de robot en lecture seule : suivi autonome refusé");
    if (safety.midMessage()) return std::string("Message BluFi en cours d'écriture : réessayer");
    const auto v = observer ? observer->view() : gw::leg::RobotView();
    const int64_t now = monotonicMs();
    if (v.devicePrevious == 0 || now - v.devicePrevious < 0 || now - v.devicePrevious > 2000)
      return std::string("État du robot absent ou périmé sur la passerelle");
    if (v.positionPrevious == 0 || now - v.positionPrevious < 0 || now - v.positionPrevious > 2000)
      return std::string("Position du robot absente ou périmée sur la passerelle");
    return std::nullopt;
  }
  // No temperature on the board: no overheating stop (the Android gateway stops at thermal level 4).
  gw::leg::Opt<std::string> hostFailure() override { return std::nullopt; }
  // Board battery at 0-4 % and no power: blades forbidden, blades-OFF moves allowed. T-Call: IP5306 levels (0 % below
  // 25 %); Olimex board: cell voltage on the conservative curve of gw_battery.h (4 % or less below 3.50 V), level
  // unknown (no rule) while 5 V is present. Same wire text as the Android gateway, which speaks of the phone: the app
  // matches it to translate it (GatewayProtocol.kt), so it is kept byte for byte.
  gw::leg::Opt<std::string> cuttingFailure() override {
    if (!healthOf) return std::nullopt;
    const auto h = healthOf();
    if (h.batteryPercent >= 0 && h.batteryPercent <= 4 && !h.charging)
      return "Batterie du téléphone posé sur le robot à " + std::to_string(h.batteryPercent) +
             " % : lames interdites (déplacement lames OFF seulement)";
    return std::nullopt;
  }
};

EspLegHost legHost;

// Route tracking on core 1 next to the robot task (same priority, as before); blob decoding on core 0 at low priority.
constexpr uint32_t LEG_STACK = 20480;
constexpr uint32_t PREPARE_STACK = 16384;

// Task of a worker: runs its bodies for good (gw_worker.h).
void workerTask(void *arg) {
  static_cast<gw::leg::Worker *>(arg)->run([](const char *what) { journal::console.printf("[leg] task body ended by an exception: %s\n", what); });
  vTaskDelete(nullptr);
}

// Task created for one body (route tracking or blob decoding), only if its worker could not be created at boot.
bool spawnTask(const char *taskName, std::function<void()> body) {
  auto *fn = new std::function<void()>(std::move(body));
  const bool leg = std::string(taskName) == gw::leg::TASK_LEG;
  const BaseType_t ok = xTaskCreatePinnedToCore(
      [](void *arg) {
        std::unique_ptr<std::function<void()>> f(static_cast<std::function<void()> *>(arg));
        try {
          (*f)();
        } catch (const std::exception &e) {
          journal::console.printf("[leg] task ended by an exception: %s\n", e.what());
        } catch (...) {
          journal::console.println("[leg] task ended by an exception");
        }
        f.reset();
        vTaskDelete(nullptr);
      },
      taskName, leg ? LEG_STACK : PREPARE_STACK, fn, leg ? 3 : 1, nullptr, leg ? 1 : 0);
  if (ok != pdPASS) {
    delete fn;
    return false;
  }
  return true;
}

}  // namespace

// Under lock. Removes the tracking commands still pending, except the rest of the message being written.
void purgeOwnLocked() {
  const int keep = currentBatch();
  queue.erase(std::remove_if(queue.begin(), queue.end(),
                             [&](const std::shared_ptr<Op> &op) { return !op->rssi && own(*op) && !(keep != 0 && op->batch == keep); }),
              queue.end());
}

// Immediate stop requested by the robot observer (bumper contact, lift, error), from the notification handling, under
// lock. Contact to bypass: zero speed only; otherwise blades OFF if needed, then zero speed.
void urgentStop(const std::string &reason, const gw::leg::LegContact *contact) {
  {
    Lock l;
    if (!ready || !chrWrite) return;
    purgeOwnLocked();
    std::vector<gw::Bytes> payloads;
    if (contact || !safety.emergencyPayloads(nowEpochMs(), payloads)) {
      payloads.clear();
      payloads.push_back(gw::Commands().stop(nowEpochMs()));
    }
    // After the rest of the message being written (same batch), before everything else.
    const int keep = currentBatch();
    auto at = queue.begin();
    while (at != queue.end() && keep != 0 && (*at)->batch == keep) ++at;
    std::vector<std::shared_ptr<Op>> ops;
    for (auto &p : payloads)
      for (auto &f : gw::Blufi::fragment(p, mtu)) {
        auto op = std::make_shared<Op>();
        op->frame = f;
        ops.push_back(op);
      }
    queue.insert(at, ops.begin(), ops.end());
    wake();
  }
  report("immediate stop of autonomous tracking: " + reason);
}

// Robot position less than 2 s old (map frame), or none.
gw::leg::Opt<gw::leg::Point> freshPosition() {
  if (!observer) return std::nullopt;
  const auto v = observer->view();
  const int64_t age = monotonicMs() - v.positionPrevious;
  if (v.positionPrevious == 0 || age < 0 || age > 2000) return std::nullopt;
  if (!v.telemetry.x || !v.telemetry.y || !std::isfinite(*v.telemetry.x) || !std::isfinite(*v.telemetry.y)) return std::nullopt;
  return gw::leg::Point(*v.telemetry.x, *v.telemetry.y);
}

// Own RSSI reading during a route tracking (under lock): a gateway fallen off the robot stops it at once.
void ownRssi(int rssi, int code) {
  if (code != 0 || !observer || !observer->active.load() || detachment.verdict()) return;
  const auto verdict = detachment.reading(monotonicMs(), rssi, freshPosition());
  if (!verdict) return;
  // The robot would come back over the phone with its blades: stopped now, the tracking ends on it at the next tick.
  urgentStop(verdict->text(), nullptr);
}

void startAutonomy() {
  gw::leg::AutonomyLimits limits;
  limits.freeBlock = [] { return heap_caps_get_largest_free_block(MALLOC_CAP_8BIT); };
  limits.freeTotal = [] { return heap_caps_get_free_size(MALLOC_CAP_8BIT); };
  // Workers created now, internal RAM still unfragmented: starting a tracking never allocates a task stack again.
  legWorker = new gw::leg::Worker();
  prepareWorker = new gw::leg::Worker();
  const bool legOk = xTaskCreatePinnedToCore(workerTask, gw::leg::TASK_LEG, LEG_STACK, legWorker, 3, &legTaskHandle, 1) == pdPASS;
  const bool prepareOk =
      xTaskCreatePinnedToCore(workerTask, gw::leg::TASK_PREPARE, PREPARE_STACK, prepareWorker, 1, &prepareTaskHandle, 0) == pdPASS;
  if (!legOk) legTaskHandle = nullptr;
  if (!prepareOk) prepareTaskHandle = nullptr;
  if (!legOk || !prepareOk) report("autonomy workers not created: tasks created on demand");
  // A worker that could not be created falls back to a task per body (the former behaviour).
  const gw::leg::Spawner spawner = gw::leg::workerSpawner(legOk ? legWorker : nullptr, prepareOk ? prepareWorker : nullptr, spawnTask);
  autonomy.reset(new gw::leg::GatewayAutonomy(
      legHost, spawner, [](const std::string &text) { journal::console.printf("[leg] %s\n", text.c_str()); },
      // Durations only (pilot absent for 20 min): monotonic, never shifted by the NTP synchronisation.
      [] { return monotonicMs(); }, limits));
}

}  // namespace internal

using namespace internal;

std::string detach(int session, bool emergency, bool *continued) {
  // Pilot lost during autonomous tracking (Wi-Fi down): tracking goes on, no safety stop is written.
  // Intentional departure: tracking is interrupted (the robot is stopped by the tracking itself).
  bool owned;
  {
    Lock l;
    owned = pilot == session;
  }
  const bool continues = owned && autonomy && autonomy->pilotDetached(!emergency);
  if (continued) *continued = continues;
  const std::string outcome = unplug(session, emergency && !continues);
  if (emergency && !continues && !outcome.empty()) {
    Lock l;
    stopAtMs = millis();
    stopOutcome = outcome;
    stopClock = clockText();
    report("safety stop: " + outcome);
  }
  return outcome;
}

bool autonomyFrame(uint8_t type, const gw::Bytes &payload) { return autonomy && autonomy->onFrame(type, payload); }

void stopAutonomy(const std::string &reason) {
  if (autonomy) autonomy->abort(0, reason);
}

AutonomyState autonomyState() {
  AutonomyState a;
  if (!autonomy) return a;
  const auto s = autonomy->status();
  a.running = s.legId != 0;
  a.legId = s.legId;
  a.index = s.index;
  a.total = s.total;
  a.orphan = s.orphan;
  a.status = s.status;
  a.last = s.last;
  return a;
}

}  // namespace robot
