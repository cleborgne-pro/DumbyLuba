#include "web_pages.h"

#include <WiFi.h>
#include <esp_heap_caps.h>

#include "gateway_internal.h"
#include "journal.h"
#include "ota.h"
#include "robot.h"
#include "session.h"

namespace web_pages {
namespace {

using namespace gateway;

String jsonEscape(const String &s) {
  String out;
  for (char c : s) {
    if (c == '"' || c == '\\') {
      out += '\\';
      out += c;
    } else if ((uint8_t)c < 0x20) out += ' ';
    else out += c;
  }
  return out;
}

String htmlEscape(const String &s) {
  String out;
  for (char c : s) {
    if (c == '<') out += "&lt;";
    else if (c == '>') out += "&gt;";
    else if (c == '&') out += "&amp;";
    else if (c == '"') out += "&quot;";
    else out += c;
  }
  return out;
}

String robotLabel(const robot::State &r) {
  const String who = r.name.empty() ? String(r.address.c_str()) : String(r.name.c_str());
  if (r.address.empty()) return "No robot: pick it from the Fold (Control via the gateway)";
  if (r.ready && r.pilot >= 0) return who + " connected over Bluetooth · piloted from the Fold";
  if (r.ready) return who + " connected over Bluetooth · waiting for the pilot phone";
  if (r.connecting) return "Bluetooth connection to " + who + "…";
  if (r.retryPaused) return who + " not connected: gateway unused for 10 min, waiting for a pilot (the robot stays free for the device using it)";
  return who + " off, out of range or held by another device: retrying automatically";
}

void handleRoot() {
  if (apActive && WiFi.status() != WL_CONNECTED) {
    web.sendHeader("Location", "/wifi");
    web.send(302, "text/plain", "");
    return;
  }
  const robot::State r = robot::state();
  const session::Info p = session::info();
  String h = F("<!doctype html><html lang=en><head><meta charset=utf-8><meta name=viewport content='width=device-width'>"
               "<meta http-equiv=refresh content=5><title>DumbyLuba gateway</title>"
               "<style>body{font-family:sans-serif;margin:1em}pre{background:#eee;padding:.5em;white-space:pre-wrap}"
               "button{font-size:1em}</style></head><body><h2>DumbyLuba gateway (ESP32)</h2>");
  if (pairingOpen() && WiFi.status() == WL_CONNECTED) {
    // Window opened by the PWR button: the pilot phone can also open the link from this page.
    const String link = pairingLink();
    h += "<p style='background:#ffd;padding:.5em'><b>Pairing open</b> (" + String(pairing.remainingMs(millis()) / 1000) +
         " s left): in the app, <b>Pair the ESP32</b>; or <a href=\"" + htmlEscape(link) +
         "\">use this gateway on this phone</a>. Code: <b>" + htmlEscape(gatewayCode) + "</b></p>";
  }
  h += "<p><b>Robot</b>: " + htmlEscape(robotLabel(r)) + "</p>";
  h += "<p><b>Pilot</b>: " + (p.active ? htmlEscape(p.peer) : String("none")) + "</p>";
  if (!r.lastStop.empty()) h += "<p><b>Last safety stop</b>: " + htmlEscape(r.lastStop.c_str()) + "</p>";
  const robot::AutonomyState a = robot::autonomyState();
  if (a.running) {
    h += "<p><b>Autonomous tracking</b>: route " + String(a.legId) + ", edge " + String(a.index) + "/" + String(a.total) +
         (a.orphan ? " · pilot absent, the robot carries on alone" : "") + "<br>" + htmlEscape(a.status.c_str()) + "</p>";
    h += F("<form method=post action=/autonomy/stop><button>Stop the autonomous tracking</button> (robot stopped, blades OFF)</form>");
  } else if (!a.last.empty()) {
    h += "<p><b>Last autonomous tracking</b>: " + htmlEscape(a.last.c_str()) + "</p>";
  }
  if (!r.address.empty())
    h += F("<form method=post action=/robot/release><button>Release the robot</button> "
           "(Mammotion app, direct Bluetooth; no more automatic reconnection)</form>");
  h += F("<p><a href=/wifi>Wi-Fi</a> · <a href=/status>JSON</a> · <a href=/log>Journal</a></p><pre>");
  h += htmlEscape(statusJson());
  h += F("</pre></body></html>");
  web.send(200, "text/html; charset=utf-8", h);
}

// Pairing link while the window opened by the PWR button is open; 403 otherwise (the code is never handed out then).
void handlePair() {
  web.sendHeader("Cache-Control", "no-store");
  if (!pairingOpen() || WiFi.status() != WL_CONNECTED) {
    web.send(403, "application/json", "{\"open\":false}");
    return;
  }
  journal::console.printf("[pairing] code handed to %s\n", web.client().remoteIP().toString().c_str());
  web.send(200, "application/json",
           "{\"open\":true,\"link\":\"" + jsonEscape(pairingLink()) + "\",\"remaining_s\":" +
               String(pairing.remainingMs(millis()) / 1000) + "}");
}

void handleAutonomyStop() {
  robot::stopAutonomy("Arrêt demandé sur la page de la passerelle");
  web.sendHeader("Location", "/");
  web.send(303, "text/plain", "");
}

void handleRelease() {
  const std::string refused = robot::release(true);
  web.sendHeader("Location", "/");
  if (!refused.empty()) web.send(409, "text/plain; charset=utf-8", refused.c_str());
  else web.send(303, "text/plain", "");
}

// Situation of the Wi-Fi page ([gw::proto::wifiPageRefusal]).
gw::proto::WifiPage wifiPage() {
  gw::proto::WifiPage p;
  p.pilotConnected = session::info().active;
  p.robotPiloted = robot::state().pilot >= 0;
  p.autonomyRunning = robot::autonomyState().running;
  p.viaAccessPoint = apActive && web.client().localIP() == WiFi.softAPIP();
  p.pairingOpen = pairingOpen();
  return p;
}

bool wifiPageRefused(bool save) {
  const gw::proto::WifiPage page = wifiPage();
  const std::string refused = gw::proto::wifiPageRefusal(page, save);
  if (refused.empty()) return false;
  const bool busy = page.autonomyRunning || page.pilotConnected || page.robotPiloted;
  journal::console.printf("[wifi] %s refused: %s\n", save ? "save" : "page", refused.c_str());
  web.send(busy ? 409 : 403, "text/plain; charset=utf-8", refused.c_str());
  return true;
}

void handleWifiForm() {
  if (wifiPageRefused(false)) return;
  const int n = WiFi.scanNetworks();
  String h = F("<!doctype html><html lang=en><head><meta charset=utf-8><meta name=viewport content='width=device-width'>"
               "<title>Wi-Fi</title><style>body{font-family:sans-serif;margin:1em}input,select{font-size:1.1em;"
               "width:100%;margin:.3em 0}</style></head><body><h2>Gateway Wi-Fi</h2>"
               "<form method=post action=/wifi><label>Network</label><select name=ssid>");
  for (int i = 0; i < n; i++) {
    const String s = WiFi.SSID(i);
    if (s.isEmpty()) continue;
    h += "<option value=\"" + htmlEscape(s) + "\"" + (s == wifiSsid ? " selected" : "") + ">" + htmlEscape(s) + " (" +
         String(WiFi.RSSI(i)) + " dBm)</option>";
  }
  WiFi.scanDelete();
  h += F("</select><label>Or type a name</label><input name=ssid_manual placeholder='(optional)'>"
         "<label>Password</label><input name=pass type=password><input type=submit value=Save></form></body></html>");
  web.send(200, "text/html; charset=utf-8", h);
}

void handleWifiSave() {
  if (wifiPageRefused(true)) return;
  String ssid = web.arg("ssid_manual");
  ssid.trim();
  if (ssid.isEmpty()) ssid = web.arg("ssid");
  if (ssid.isEmpty()) {
    web.send(400, "text/plain; charset=utf-8", "Network name missing");
    return;
  }
  prefs.putString("ssid", ssid);
  prefs.putString("pass", web.arg("pass"));
  web.send(200, "text/html; charset=utf-8",
           "<meta charset=utf-8><p>Saved. Restarting and connecting to \"" + htmlEscape(ssid) + "\".</p>");
  delay(800);
  ESP.restart();
}

}  // namespace

String statusJson() {
  const robot::State r = robot::state();
  const session::Info p = session::info();
  const bool sta = WiFi.status() == WL_CONNECTED;
  String j = "{";
  j += "\"firmware\":\"" + String(fwVersion()) + "\",";
  j += "\"board\":\"" + String(board::NAME) + "\",";
  j += "\"uptime_s\":" + String(millis() / 1000) + ",";
  j += "\"reset_reason\":\"" + String(journal::startReasonText()) + "\",";
  // Internal RAM (task stacks, Wi-Fi, Bluetooth): free, lowest since boot, largest block a task stack could get.
  // heap_free/heap_min: every internal region (ESP.getFreeHeap, including the IRAM left over, 32-bit access only);
  // heap_internal_free/heap_internal_min: byte-addressable internal RAM only (DRAM), what malloc and the stacks use.
  j += "\"heap_free\":" + String(ESP.getFreeHeap()) + ",\"heap_min\":" + String(ESP.getMinFreeHeap()) +
       ",\"heap_largest_internal\":" + String((uint32_t)heap_caps_get_largest_free_block(MALLOC_CAP_INTERNAL | MALLOC_CAP_8BIT)) +
       ",\"heap_internal_free\":" + String((uint32_t)heap_caps_get_free_size(MALLOC_CAP_INTERNAL | MALLOC_CAP_8BIT)) +
       ",\"heap_internal_min\":" + String((uint32_t)heap_caps_get_minimum_free_size(MALLOC_CAP_INTERNAL | MALLOC_CAP_8BIT)) + ",";
  const robot::TaskStats tasks = robot::taskStats();
  j += "\"tasks\":{\"robot_stack_free\":" + String(tasks.robotStackFree) + ",\"notify_stack_free\":" + String(tasks.notifyStackFree) +
       ",\"leg_stack_free\":" + String(tasks.legStackFree) + ",\"prepare_stack_free\":" + String(tasks.prepareStackFree) +
       ",\"legs_run\":" + String(tasks.legsRun) + "},";
  // T-Call: IP5306 fields. Olimex board: no IP5306, charge state not readable (ip5306_ok, keep_on, charge_full left out).
  j += "\"power\":{";
  if (board::IP5306)
    j += "\"ip5306_ok\":" + String(power.ok ? "true" : "false") + ",\"keep_on\":" + String(power.keepOn ? "true" : "false") + ",";
  j += "\"vin_present\":" + String(power.vin ? "true" : "false");
  if (board::IP5306)
    j += ",\"charge_full\":" + String(power.full ? "true" : "false") + ",\"level_step\":" + String(power.step);
  j += ",\"level_percent\":" + String(power.level) + ",\"battery_mv\":" + String(power.batteryMv) + "},";
  j += "\"wifi\":{\"connected\":" + String(sta ? "true" : "false") + ",\"ssid\":\"" + jsonEscape(wifiSsid) + "\",\"ip\":\"" +
       (sta ? WiFi.localIP().toString() : String("")) + "\",\"rssi_dbm\":" + String(sta ? WiFi.RSSI() : 0) +
       ",\"disconnects\":" + String(wifiDisconnects) + ",\"last_disconnect_reason\":" + String(wifiLastDisconnectReason) +
       ",\"last_outage_ms\":" + String(wifiLastOutageMs) + ",\"max_outage_ms\":" + String(wifiMaxOutageMs) +
       ",\"channel\":" + String(sta ? WiFi.channel() : 0) + ",\"ps\":\"" + wifiPsEffective() + "\",\"ap_active\":" +
       String(apActive ? "true" : "false") + "},";
  j += "\"robot\":{\"address\":\"" + jsonEscape(r.address.c_str()) + "\",\"name\":\"" + jsonEscape(r.name.c_str()) +
       "\",\"ready\":" + String(r.ready ? "true" : "false") + ",\"connecting\":" + String(r.connecting ? "true" : "false") +
       ",\"retry_paused\":" + String(r.retryPaused ? "true" : "false") +
       ",\"mtu\":" + String(r.mtu) + ",\"pilot\":" + String(r.pilot >= 0 ? "true" : "false") +
       ",\"writes\":" + String(r.writes) + ",\"notifications\":" + String(r.notifications) +
       ",\"last_notification_age_s\":" + String(r.lastNotifyMs ? (long)((millis() - r.lastNotifyMs) / 1000) : -1L) +
       ",\"last_stop\":\"" + jsonEscape(r.lastStop.c_str()) + "\"},";
  j += "\"pilot\":{\"connected\":" + String(p.active ? "true" : "false") + ",\"peer\":\"" + p.peer + "\",\"frames_in\":" +
       String(p.framesIn) + ",\"frames_out\":" + String(p.framesOut) + ",\"last\":\"" + jsonEscape(p.last) + "\"},";
  const robot::AutonomyState a = robot::autonomyState();
  j += "\"autonomy\":{\"running\":" + String(a.running ? "true" : "false") + ",\"leg\":" + String(a.legId) +
       ",\"edge\":" + String(a.index) + ",\"edges\":" + String(a.total) + ",\"without_pilot\":" + String(a.orphan ? "true" : "false") +
       ",\"status\":\"" + jsonEscape(a.status.c_str()) + "\",\"last\":\"" + jsonEscape(a.last.c_str()) + "\"},";
  j += "\"psram\":{\"size\":" + String(ESP.getPsramSize()) + ",\"free\":" + String(ESP.getFreePsram()) +
       ",\"largest_block\":" + String((uint32_t)heap_caps_get_largest_free_block(MALLOC_CAP_8BIT)) + "},";
  // Never the code itself: /status is readable by anyone on the Wi-Fi at any time.
  const bool pairOpen = pairingOpen();
  j += "\"pairing\":{\"open\":" + String(pairOpen ? "true" : "false") +
       ",\"remaining_s\":" + String(pairing.remainingMs(millis()) / 1000) + "},";
  j += "\"ota\":" + ota::statusJson();
  j += "}";
  return j;
}

void registerRoutes() {
  web.on("/", handleRoot);
  web.on("/status", [] { web.send(200, "application/json", statusJson()); });
  web.on("/log", [] { web.send(200, "text/plain; charset=utf-8", journal::text()); });
  web.on("/wifi", HTTP_GET, handleWifiForm);
  web.on("/wifi", HTTP_POST, handleWifiSave);
  web.on("/robot/release", HTTP_POST, handleRelease);
  web.on("/autonomy/stop", HTTP_POST, handleAutonomyStop);
  web.on("/pair", HTTP_GET, handlePair);
}

}  // namespace web_pages
