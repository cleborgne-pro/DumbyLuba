#include "console_cmd.h"

#include <WiFi.h>
#include <esp_wifi.h>

#include "gateway_internal.h"
#include "journal.h"
#include "ota.h"
#include "robot.h"
#include "session.h"
#include "web_pages.h"

namespace console_cmd {
namespace {

using namespace gateway;

String serialLine;

void printStatus() { Serial.println(web_pages::statusJson()); }

void handleCommand(String cmd) {
  cmd.trim();
  if (cmd.startsWith("wifi ")) {
    const String rest = cmd.substring(5);
    const int sep = rest.indexOf('|');
    if (sep <= 0) {
      Serial.println("usage: wifi NAME|PASSWORD");
      return;
    }
    prefs.putString("ssid", rest.substring(0, sep));
    prefs.putString("pass", rest.substring(sep + 1));
    journal::console.println("[wifi] saved, restarting");
    delay(300);
    ESP.restart();
  } else if (cmd.startsWith("code ")) {
    const String c = cmd.substring(5);
    if (!validCode(c)) {
      Serial.println("usage: code NNNNNN (six digits)");
      return;
    }
    gatewayCode = c;
    prefs.putString("code", c);
    session::setCode(c);
    Serial.printf("[gateway] code: %s\n", c.c_str());
  } else if (cmd == "code") {
    Serial.printf("[gateway] code: %s\n", gatewayCode.c_str());
  } else if (cmd == "pair") {
    // Same link as the Android gateway's pairing QR code (Pilot: Service → Wi-Fi gateway → scan or open the link).
    // Carries the code: only shown on the serial console, never on the web pages.
    if (WiFi.status() != WL_CONNECTED) Serial.println("[gateway] pairing link: no Wi-Fi address yet");
    else Serial.printf("[gateway] pairing link: %s\n",
                       gw::proto::pairingUri(WiFi.localIP().toString().c_str(), gw::proto::PORT, gatewayCode.c_str(),
                                             "ESP32").c_str());
  } else if (cmd == "status") {
    printStatus();
  } else if (cmd == "log") {
    Serial.print(journal::text());
  } else if (cmd == "release") {
    const std::string refused = robot::release(true);
    journal::console.println(refused.empty() ? "[robot] released" : refused.c_str());
  } else if (cmd == "forget-wifi") {
    prefs.remove("ssid");
    prefs.remove("pass");
    journal::console.println("[wifi] erased, restarting");
    delay(300);
    ESP.restart();
  } else if (cmd == "wifi-ps none" || cmd == "wifi-ps min") {
    wifiPsWanted = cmd.endsWith("none") ? WIFI_PS_NONE : WIFI_PS_MIN_MODEM;
    prefs.putString("wifi_ps", wifiPsName(wifiPsWanted));
    if (WiFi.getMode() & WIFI_MODE_STA) applyWifiPowerSave();
    else WiFi.setSleep(wifiPsWanted);
    journal::console.printf("[wifi] power save: %s (in force: %s)\n", wifiPsName(wifiPsWanted), wifiPsEffective());
  } else if (cmd == "wifi-ps") {
    journal::console.printf("[wifi] power save: %s (in force: %s)\n", wifiPsName(wifiPsWanted), wifiPsEffective());
  } else if (cmd == "ap-pass") {
    Serial.printf("[wifi] access point \"%s\", password %s\n", apName.c_str(), apPassword.c_str());
  } else if (cmd == "reboot") {
    ESP.restart();
  } else if (cmd == "crash") {
    // Check of the journal: the lines before a crash must be readable on /log after the restart (serial console only).
    journal::console.println("[journal] deliberate crash (crash command)");
    Serial.flush();
    abort();
  } else if (cmd == "ota") {
    Serial.println(ota::statusJson());
  } else if (cmd == "ota-mowing on" || cmd == "ota-mowing off") {
    ota::setAllowWhilePiloted(cmd.endsWith("on"));
  } else if (!cmd.isEmpty()) {
    Serial.println("commands: status | log | code [NNNNNN] | pair | release | wifi NAME|PASSWORD | forget-wifi | wifi-ps [none|min] | "
                   "ap-pass | reboot | crash | ota | ota-mowing on|off");
  }
}

}  // namespace

void poll() {
  while (Serial.available()) {
    const char c = (char)Serial.read();
    if (c == '\n' || c == '\r') {
      if (!serialLine.isEmpty()) handleCommand(serialLine);
      serialLine = "";
    } else if (serialLine.length() < 200) {
      serialLine += c;
    }
  }
}

}  // namespace console_cmd
