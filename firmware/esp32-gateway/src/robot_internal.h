#pragma once

#include "robot.h"

#include <NimBLEDevice.h>
#include <Preferences.h>

#include <deque>
#include <functional>
#include <map>
#include <memory>

#include "gw_autonomy.h"
#include "gw_commands.h"
#include "gw_detachment.h"
#include "gw_observer.h"
#include "gw_reconnect.h"
#include "gw_safety.h"
#include "gw_worker.h"

namespace robot::internal {

constexpr uint32_t KEEPALIVE_MS = 5000;
constexpr uint32_t ACK_TIMEOUT_MS = 1500;
constexpr uint32_t RETRY_MS = 10000;
constexpr uint32_t SCAN_MS = 6000;
constexpr uint32_t STOP_REPORT_MS = 30UL * 60UL * 1000UL;
constexpr int GATT_TIMEOUT = 8;   // code sent to the pilot when the gateway gives up (GATT_CONN_TIMEOUT)
constexpr int GATT_ERROR = 133;   // write refused by the Bluetooth stack
// BLE connection parameters (units: 1.25 ms for the intervals, 10 ms for the timeout, 0.625 ms for the scan).
constexpr uint16_t CONN_INTERVAL_MIN = 12;         // 15 ms
constexpr uint16_t CONN_INTERVAL_MAX = 24;         // 30 ms
constexpr uint16_t CONN_SUPERVISION_TIMEOUT = 256;  // 2.56 s (NimBLE default)
constexpr uint16_t CONNECT_SCAN_INTERVAL = 32;     // 20 ms
constexpr uint16_t CONNECT_SCAN_WINDOW = 16;       // 10 ms
extern const NimBLEUUID SERVICE_UUID;
extern const NimBLEUUID WRITE_UUID;
extern const NimBLEUUID NOTIFY_UUID;

struct Done {
  SemaphoreHandle_t sem = xSemaphoreCreateBinary();
  volatile int code = -1;
  ~Done() { vSemaphoreDelete(sem); }
};

struct Op {
  bool rssi = false;
  gw::Bytes frame;
  int owner = -1;
  std::shared_ptr<Done> done;
  bool completed = false;
  // Autonomous tracking writes: [label] (blade gates, write delays), one message = several frames of one [batch].
  std::string label;
  int batch = 0;
  bool last = true;
  bool setpoint = false;  // non-zero motion setpoint: replaced by the next setpoint while pending (never a stop)
};

// Own write of the gateway (keep-alive, tracking command) that nobody waits for: may be purged.
inline bool own(const Op &op) { return op.owner < 0 && !op.done; }

enum EventKind : uint8_t { EV_NOTIFY, EV_DISCONNECT };
struct Event {
  EventKind kind;
  uint32_t generation;
  gw::Bytes *data;
};

extern SemaphoreHandle_t mtx;
extern QueueHandle_t events;
extern TaskHandle_t task;
extern TaskHandle_t notifyTaskHandle;
extern gw::leg::Worker *legWorker;
extern gw::leg::Worker *prepareWorker;
extern TaskHandle_t legTaskHandle;
extern TaskHandle_t prepareTaskHandle;
extern SemaphoreHandle_t wakeSem;
extern PilotSink sink;
extern Preferences prefs;

extern NimBLEClient *client;
extern NimBLERemoteCharacteristic *chrWrite;

extern std::string address;
extern std::string name;
extern uint8_t addressType;
extern std::map<std::string, uint8_t> seenTypes;

extern volatile uint32_t generation;
extern bool ready;
extern bool connecting;
extern bool connectNow;
extern uint32_t lastAttemptMs;
extern gw::ReconnectPolicy reconnect;
extern bool retryPaused;
extern int mtu;

extern gw::Blufi blufi;
extern gw::Safety safety;
extern gw::Commands commands;
extern std::deque<std::shared_ptr<Op>> queue;
extern std::shared_ptr<Op> current;
extern uint32_t inFlightSince;

extern int pilot;
extern bool pilotSynced;
extern uint32_t lastKeepalive;
extern bool scanPending;
extern int scanRequester;

extern PilotSink legSink;
extern std::function<gw::proto::Health()> healthOf;
extern std::shared_ptr<gw::leg::RobotObserver> observer;
extern gw::leg::LegEnv::WrittenListener ownWritten;
extern int ownWriteFailedCode;
extern bool ownWriteFailed;
extern int batchCounter;
extern gw::leg::GatewayDetachment detachment;
extern int64_t ownRssiAt;
extern std::unique_ptr<gw::leg::GatewayAutonomy> autonomy;

extern uint32_t stopAtMs;
extern std::string stopOutcome;
extern std::string stopClock;
extern State stats;

struct Lock {
  Lock() { xSemaphoreTakeRecursive(mtx, portMAX_DELAY); }
  ~Lock() { xSemaphoreGiveRecursive(mtx); }
};

void report(const std::string &text);
int64_t monotonicMs();
void toPilot(int session, uint8_t type, const gw::Bytes &payload = {});
gw::Bytes text(const std::string &s);
uint64_t nowEpochMs();
std::shared_ptr<gw::leg::RobotObserver> newObserver();
std::string clockText();
std::string upper(std::string s);
void wake();
void remember();
void complete(const std::shared_ptr<Op> &op, int code, int rssi = 0, int gattMs = 0);
void failPending();
std::string emergencyWrite(uint32_t gen);
std::string unplug(int old, bool emergency);

// Implemented in robot_ble.cpp
void initBleWriteSync();
NimBLEClientCallbacks &clientCallbacksInstance();
void closeLink(const char *reason);
void drop(const char *reason);
void connect(const std::string &addr, const std::string &nm);
void handleEvent(const Event &e);
void connectRobot(uint32_t gen, std::string addr, uint8_t type);
void doScan();
void execute(const std::shared_ptr<Op> &op, uint32_t gen);

// Implemented in robot_autonomy.cpp
void purgeOwnLocked();
void urgentStop(const std::string &reason, const gw::leg::LegContact *contact);
gw::leg::Opt<gw::leg::Point> freshPosition();
void ownRssi(int rssi, int code);
void startAutonomy();

}  // namespace robot::internal
