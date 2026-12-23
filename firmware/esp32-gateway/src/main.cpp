// ESP32 gateway mounted on the LUBA (LILYGO TTGO T-Call V1.3 or Olimex ESP32-S3-DevKit-Lipo, see board.h): replaces
// the Redmi.
//
// The Fold ("Control via the gateway") finds it over mDNS (_dumbyluba._tcp), authenticates with the six-digit
// code and picks the robot; the gateway connects to it over Bluetooth and relays the BluFi frames. It decides
// no command of its own, except the safety stop when the pilot goes silent for more than 2 s.
//
// Wi-Fi: with no saved network, access point "DumbyLuba-ESP32-xxxx" (password unique to the board,
// generated at first boot: serial console, ap-pass command),
// setup page http://192.168.4.1/wifi. Status page: http://dumbyluba-esp32.local/
//
// Update over Wi-Fi: pio run -e ota -t upload (T-Call) or -e ota-s3lipo (src/ota.cpp, tools/ota_upload.py).

#include <Arduino.h>
#include <DNSServer.h>
#include <ESPmDNS.h>
#include <Preferences.h>
#include <WebServer.h>
#include <WiFi.h>
#include <esp_heap_caps.h>
#include <esp_mac.h>
#include <esp_random.h>
#include <esp_system.h>
#include <esp_wifi.h>

#include "board.h"
#include "console_cmd.h"
#include "gateway_internal.h"
#include "gw_battery_steps.h"
#include "gw_ota.h"
#include "journal.h"
#include "ota.h"
#include "robot.h"
#include "session.h"
#include "web_pages.h"

static const char *FW_VERSION = "gateway-0.6.1";
static const char *HOSTNAME = "dumbyluba-esp32";
// mDNS instance name shown by the app, same naming as the phone gateway service (kept unchanged).
static const char *INSTANCE = "DumbyLuba passerelle ESP32";

namespace gateway {

const char *fwVersion() { return FW_VERSION; }

// ---------------------------------------------------------------- Power (board.h)

board::Power power;
static portMUX_TYPE healthMux = portMUX_INITIALIZER_UNLOCKED;
static gw::proto::Health health;
// T-Call: the IP5306 only gives 4 LED steps; the level is spread inside the current step from the time spent in it
// (gw_battery_steps.h). The learned duration of each step is kept in non-volatile memory.
static gw::battery::StepEstimator stepEstimator;
static void saveBatteryLearning();

// Health status sent to the pilot every 5 s (updated here, read by the session task).
static void updateHealth() {
  board::readPower(power);
  if (board::IP5306 && power.ok) {
    power.level = stepEstimator.update(power.step, power.vin, power.full, millis());
    if (stepEstimator.takeLearnedChanged()) saveBatteryLearning();
  }
  gw::proto::Health h;
  h.batteryPercent = power.ok ? power.level : -1;
  h.charging = power.vin;
  h.wifiRssiDbm = WiFi.status() == WL_CONNECTED ? WiFi.RSSI() : -1000;
  h.batteryExempt = true;
  h.screenOn = false;
  portENTER_CRITICAL(&healthMux);
  health = h;
  portEXIT_CRITICAL(&healthMux);
}

static gw::proto::Health currentHealth() {
  portENTER_CRITICAL(&healthMux);
  gw::proto::Health h = health;
  portEXIT_CRITICAL(&healthMux);
  return h;
}

// ---------------------------------------------------------------- Settings

Preferences prefs;

static String batteryStepKey(int band) { return "bat_s" + String((band + 1) * gw::battery::STEP_PERCENT); }

static void loadBatteryLearning() {
  for (int band = 0; band < gw::battery::BANDS; ++band) stepEstimator.setLearnedMs(band, prefs.getUInt(batteryStepKey(band).c_str(), 0));
}

static void saveBatteryLearning() {
  for (int band = 0; band < gw::battery::BANDS; ++band) prefs.putUInt(batteryStepKey(band).c_str(), stepEstimator.learnedMs(band));
}

// Access point password: drawn at random at first boot, unique to each board and kept in non-volatile
// memory (no shared password published with the code). Shown on the serial console.
String apPassword;

static String newApPassword() {
  static const char ALPHABET[] = "abcdefghjkmnpqrstuvwxyz23456789";  // no ambiguous characters (l, 1, o, 0, i)
  String pass;
  for (int i = 0; i < 12; ++i) pass += ALPHABET[esp_random() % (sizeof(ALPHABET) - 1)];
  return pass;
}

static void loadApPassword() {
  apPassword = prefs.getString("ap_pass", "");
  if (apPassword.length() < 8) {
    apPassword = newApPassword();
    prefs.putString("ap_pass", apPassword);
  }
}
String wifiSsid, wifiPass, gatewayCode;

static String newCode() {
  char buf[8];
  snprintf(buf, sizeof(buf), "%06u", (unsigned)(esp_random() % 1000000));
  return buf;
}

// Pairing by a reset: a short press on the T-Call's PWR button (or a reset through EN on another board) resets the
// ESP32, seen as a power-on, which opens the window during which GET /pair hands the code to the pilot phone (app:
// "Pair the ESP32"). Not opened by a software restart, an update, a crash or a watchdog: only someone at the robot (or
// powering the board up) can open it.
gw::proto::PairingWindow pairing;

bool pairingOpen() { return pairing.isOpen(millis(), session::info().authenticated); }

String pairingLink() {
  return gw::proto::pairingUri(WiFi.localIP().toString().c_str(), gw::proto::PORT, gatewayCode.c_str(), "ESP32").c_str();
}

bool validCode(const String &c) {
  if (c.length() != 6) return false;
  for (char ch : c)
    if (ch < '0' || ch > '9') return false;
  return true;
}

// ---------------------------------------------------------------- Wi-Fi

WebServer web(80);
static DNSServer dns;
bool apActive = false;
static bool mdnsStarted = false;
static uint32_t staConnectedSinceMs = 0;
uint32_t wifiDisconnects = 0;
int wifiLastDisconnectReason = 0;  // wifi_err_reason_t of the last loss (200: beacon timeout, 8: left...)
// Station outages, from the loss to the new IP address (the pilot stops the robot after 2 s of silence). Written by
// the Wi-Fi event task, read by /status.
static volatile uint32_t wifiOutageSinceMs = 0;  // 0: no outage in progress
volatile uint32_t wifiLastOutageMs = 0;
volatile uint32_t wifiMaxOutageMs = 0;
String apName;

// Wi-Fi modem sleep of the station, setting "wifi-ps none|min" (stored, default none). With modem sleep (WIFI_PS_MIN_MODEM)
// the station only wakes at the router's DTIM beacons, the main cause of receive latency from the pilot. IDF 4.4 aborted
// when Bluetooth started with power save off; IDF 5 accepts WIFI_PS_NONE alongside Bluetooth (esp-idf commit 728cd24):
// Wi-Fi then stays awake during all its coexistence time slices, the radio still being shared with Bluetooth.
wifi_ps_type_t wifiPsWanted = WIFI_PS_NONE;

const char *wifiPsName(wifi_ps_type_t t) {
  switch (t) {
    case WIFI_PS_NONE: return "none";
    case WIFI_PS_MIN_MODEM: return "min";
    case WIFI_PS_MAX_MODEM: return "max";
  }
  return "unknown";
}

// Mode in force in the Wi-Fi driver ("unknown" before the driver starts).
const char *wifiPsEffective() {
  wifi_ps_type_t t;
  return esp_wifi_get_ps(&t) == ESP_OK ? wifiPsName(t) : "unknown";
}

// Applies the setting to the started station; a refused "none" falls back to the minimum modem sleep, logged.
void applyWifiPowerSave() {
  wifi_ps_type_t applied = wifiPsWanted;
  esp_err_t err = esp_wifi_set_ps(applied);
  if (err != ESP_OK && applied != WIFI_PS_MIN_MODEM) {
    journal::console.printf("[wifi] power save \"%s\" refused (%s): falling back to \"min\"\n", wifiPsName(applied), esp_err_to_name(err));
    applied = WIFI_PS_MIN_MODEM;
    err = esp_wifi_set_ps(applied);
  }
  if (err != ESP_OK) journal::console.printf("[wifi] power save \"%s\" refused (%s)\n", wifiPsName(applied), esp_err_to_name(err));
  // Also the mode the Arduino core applies at each station start.
  WiFi.setSleep(applied);
}

static void startAccessPoint() {
  if (apActive) return;
  WiFi.mode(WIFI_AP_STA);
  WiFi.softAP(apName.c_str(), apPassword.c_str());
  dns.start(53, "*", WiFi.softAPIP());
  apActive = true;
  journal::console.printf("[wifi] access point \"%s\" -> http://%s/wifi\n", apName.c_str(), WiFi.softAPIP().toString().c_str());
  Serial.printf("[wifi] access point password: %s\n", apPassword.c_str());
}

static void stopAccessPoint() {
  if (!apActive) return;
  dns.stop();
  WiFi.softAPdisconnect(true);
  WiFi.mode(WIFI_STA);
  apActive = false;
  journal::console.println("[wifi] access point closed");
}

static void beginStation() {
  if (wifiSsid.isEmpty()) return;
  WiFi.begin(wifiSsid.c_str(), wifiPass.c_str());
}

static void onWifiEvent(WiFiEvent_t event, WiFiEventInfo_t info) {
  if (event == ARDUINO_EVENT_WIFI_STA_START) {
    // Highest transmit power, stated rather than left to the defaults (the gateway is under the robot's shell).
    WiFi.setTxPower(WIFI_POWER_19_5dBm);
    // 20 MHz channel: sturdier than 40 MHz on 2.4 GHz with a weak signal, and leaves room for Bluetooth.
    const esp_err_t bw = esp_wifi_set_bandwidth(WIFI_IF_STA, WIFI_BW_HT20);
    if (bw != ESP_OK) journal::console.printf("[wifi] 20 MHz bandwidth refused (%d)\n", bw);
    applyWifiPowerSave();
  } else if (event == ARDUINO_EVENT_WIFI_STA_GOT_IP) {
    staConnectedSinceMs = millis();
    if (wifiOutageSinceMs) {
      const uint32_t outage = staConnectedSinceMs - wifiOutageSinceMs;
      wifiLastOutageMs = outage;
      if (outage > wifiMaxOutageMs) wifiMaxOutageMs = outage;
      wifiOutageSinceMs = 0;
      journal::console.printf("[wifi] outage lasted %u ms\n", (unsigned)outage);
    }
    journal::console.printf("[wifi] connected: %s, signal %d dBm, channel %d, power save %s\n", WiFi.localIP().toString().c_str(), WiFi.RSSI(),
                            WiFi.channel(), wifiPsEffective());
  } else if (event == ARDUINO_EVENT_WIFI_STA_DISCONNECTED) {
    if (staConnectedSinceMs) {
      wifiDisconnects++;
      wifiLastDisconnectReason = info.wifi_sta_disconnected.reason;
      wifiOutageSinceMs = millis();
      journal::console.printf("[wifi] disconnected (reason %d)\n", wifiLastDisconnectReason);
    }
    staConnectedSinceMs = 0;
  }
}

}  // namespace gateway

using namespace gateway;

// ---------------------------------------------------------------- Startup

void setup() {
  // Room for the console lines of the robot, notify and pilot tasks: they no longer wait on the 128-byte UART FIFO.
  Serial.setTxBufferSize(1024);
  Serial.begin(115200);
  delay(200);
  board::begin();
  updateHealth();

  prefs.begin("gateway", false);
  // Before the first journal line: keeps the lines of the previous run and records this start (GET /log).
  journal::begin(prefs);
  loadBatteryLearning();
  loadApPassword();
  wifiSsid = prefs.getString("ssid", "");
  wifiPass = prefs.getString("pass", "");
  // Network saved by the diagnostic program: reused as is.
  if (wifiSsid.isEmpty()) {
    Preferences old;
    if (old.begin("wifi", true)) {
      wifiSsid = old.getString("ssid", "");
      wifiPass = old.getString("pass", "");
      old.end();
      if (!wifiSsid.isEmpty()) {
        prefs.putString("ssid", wifiSsid);
        prefs.putString("pass", wifiPass);
      }
    }
  }
  wifiPsWanted = prefs.getString("wifi_ps", "none") == "min" ? WIFI_PS_MIN_MODEM : WIFI_PS_NONE;
  gatewayCode = prefs.getString("code", "");
  if (!validCode(gatewayCode)) {
    gatewayCode = newCode();
    prefs.putString("code", gatewayCode);
  }

  journal::console.println();
  journal::console.printf("DumbyLuba gateway %s (%s) — %s, started by: %s\n", FW_VERSION, board::NAME, board::describe(power).c_str(),
                          journal::startReasonText());
  Serial.printf("[gateway] code to enter on the Fold: %s\n", gatewayCode.c_str());

  // Station MAC read from the eFuse: with arduino-esp32 3.x, WiFi.macAddress() before WiFi.mode() leaves the buffer
  // untouched (no network interface yet), while 2.x read this same address.
  uint8_t mac[6] = {0};
  esp_read_mac(mac, ESP_MAC_WIFI_STA);
  char suffix[5];
  snprintf(suffix, sizeof(suffix), "%02X%02X", mac[4], mac[5]);
  apName = String("DumbyLuba-ESP32-") + suffix;

  WiFi.onEvent(onWifiEvent);
  WiFi.setHostname(HOSTNAME);
  // Join the strongest access point of the network (default: the first one found on the lowest channel, possibly a
  // distant repeater of a mesh); also used by the automatic reconnections. Modem sleep: "wifi-ps" setting, none by
  // default (allowed alongside Bluetooth since IDF 5), applied at the station start (onWifiEvent).
  WiFi.setScanMethod(WIFI_ALL_CHANNEL_SCAN);
  WiFi.setSortMethod(WIFI_CONNECT_AP_BY_SIGNAL);
  WiFi.setSleep(wifiPsWanted);
  WiFi.mode(WIFI_STA);
  WiFi.setAutoReconnect(true);
  if (wifiSsid.isEmpty()) {
    startAccessPoint();
  } else {
    beginStation();
    const uint32_t t0 = millis();
    while (WiFi.status() != WL_CONNECTED && millis() - t0 < 20000) delay(100);
    if (WiFi.status() != WL_CONNECTED) {
      startAccessPoint();
      beginStation();
    }
  }
  configTzTime("CET-1CEST,M3.5.0,M10.5.0/3", "pool.ntp.org", "time.google.com");

  web_pages::registerRoutes();
  ota::Hooks otaHooks;
  otaHooks.code = [] { return gatewayCode; };
  otaHooks.pilotConnected = [] { return session::info().active; };
  otaHooks.robotPiloted = [] { return robot::state().pilot >= 0; };
  otaHooks.autonomyRunning = [] { return robot::autonomyState().running; };
  otaHooks.announce = [](const String &t) { session::announce(gw::ota::BEGIN_EVENT, t); };
  otaHooks.closePilot = [](uint32_t timeoutMs) { return session::closeActive("gateway update", timeoutMs); };
  otaHooks.block = [](const String &reason) { session::setBlocked(reason); };
  ota::begin(web, otaHooks);
  web.onNotFound([] {
    if (apActive) {
      web.sendHeader("Location", String("http://") + WiFi.softAPIP().toString() + "/wifi");
      web.send(302, "text/plain", "");
    } else {
      web.send(404, "text/plain", "not found");
    }
  });
  web.begin();

  session::begin(gatewayCode, currentHealth);
  robot::begin(session::deliver, session::deliverLeg, currentHealth);
  // A reset through EN (T-Call PWR button, a reset button, the USB-serial auto-reset) is reported as a power-on
  // (ESP_RST_EXT on other chips).
  const esp_reset_reason_t reset = esp_reset_reason();
  if (reset == ESP_RST_POWERON || reset == ESP_RST_EXT) {
    pairing.open(millis(), session::info().authenticated);
    journal::console.printf("[pairing] open for %u s (reset or power-on): \"Pair the ESP32\" in the app\n",
                            (unsigned)(gw::proto::PairingWindow::DURATION_MS / 1000));
  }
  Serial.println("Commands: status | log | code [NNNNNN] | pair | release | wifi NAME|PASSWORD | forget-wifi | wifi-ps [none|min] | "
                 "ap-pass | reboot | crash | ota | ota-mowing on|off");
}

void loop() {
  static uint32_t lastHealth = 0, lastLed = 0, lastRetry = 0, lastLog = 0;
  static bool ledOn = false;

  console_cmd::poll();
  web.handleClient();
  if (apActive) dns.processNextRequest();
  session::poll();
  robot::watchdog();

  const bool sta = WiFi.status() == WL_CONNECTED;
  ota::poll(sta);
  if (sta && !mdnsStarted && MDNS.begin(HOSTNAME)) {
    MDNS.setInstanceName(INSTANCE);
    MDNS.addService("dumbyluba", "tcp", gw::proto::PORT);
    MDNS.addService("http", "tcp", 80);
    mdnsStarted = true;
    journal::console.printf("[wifi] advertised as \"%s\"; status page http://%s.local/ (%s)\n", INSTANCE, HOSTNAME,
                            WiFi.localIP().toString().c_str());
  }
  if (apActive && sta && staConnectedSinceMs && millis() - staConnectedSinceMs > 60000) stopAccessPoint();
  const bool apInUse = apActive && WiFi.softAPgetStationNum() > 0;
  if (!sta && !apInUse && !wifiSsid.isEmpty() && millis() - lastRetry > 30000) {
    lastRetry = millis();
    beginStation();
  }
  // LED: slow if robot connected, medium if Wi-Fi only, fast otherwise; double flash while pairing is open.
  static uint32_t period = 120;
  static bool pairBlink = false;
  static uint8_t pairStep = 0;
  if (millis() - lastHealth > 1000) {
    lastHealth = millis();
    updateHealth();
    period = robot::state().ready ? 1000 : (sta ? 400 : 120);
    pairBlink = pairingOpen();
  }
  if (pairBlink) {
    // on 100 ms, off 100 ms, on 100 ms, off 700 ms
    static const uint16_t STEPS[] = {100, 100, 100, 700};
    if (millis() - lastLed > STEPS[pairStep]) {
      lastLed = millis();
      pairStep = (pairStep + 1) % 4;
      ledOn = pairStep == 0 || pairStep == 2;
      board::led(ledOn);
    }
  } else if (millis() - lastLed > period) {
    lastLed = millis();
    ledOn = !ledOn;
    board::led(ledOn);
  }
  if (millis() - lastLog > 30000) {
    lastLog = millis();
    const robot::State r = robot::state();
    const session::Info p = session::info();
    journal::noteState(sta, r.ready, power.level, power.vin);
    // power=usb: external 5 V present (USB, or the wireless receiver on the Olimex board); mV only where the board measures it.
    char batteryMv[24] = "";
    if (power.batteryMv >= 0) snprintf(batteryMv, sizeof(batteryMv), " battery=%dmV", power.batteryMv);
    journal::console.printf("[state] %lus wifi=%s rssi=%d | robot=%s%s | pilot=%s | power=%s level=%d%%%s | heap=%u internal=%u min=%u\n",
                            (unsigned long)(millis() / 1000), sta ? "ok" : "no", sta ? WiFi.RSSI() : 0,
                            r.address.empty() ? "none" : (r.name.empty() ? r.address.c_str() : r.name.c_str()),
                            r.ready ? " (connected)" : (r.connecting ? " (connecting…)" : ""), p.active ? p.peer.c_str() : "none",
                            power.vin ? "usb" : "battery", power.level, batteryMv, ESP.getFreeHeap(),
                            (unsigned)heap_caps_get_free_size(MALLOC_CAP_INTERNAL | MALLOC_CAP_8BIT),
                            (unsigned)heap_caps_get_minimum_free_size(MALLOC_CAP_INTERNAL | MALLOC_CAP_8BIT));
  }
  delay(2);
}
