#pragma once

#include <Arduino.h>
#include <Preferences.h>
#include <WebServer.h>
#include <esp_wifi.h>

#include "board.h"
#include "gw_protocol.h"

namespace gateway {

extern board::Power power;
extern Preferences prefs;
extern String apPassword;
extern String wifiSsid;
extern String wifiPass;
extern String gatewayCode;
extern gw::proto::PairingWindow pairing;
extern WebServer web;
extern bool apActive;
extern uint32_t wifiDisconnects;
extern int wifiLastDisconnectReason;
extern volatile uint32_t wifiLastOutageMs;
extern volatile uint32_t wifiMaxOutageMs;
extern String apName;
extern wifi_ps_type_t wifiPsWanted;

const char *fwVersion();
const char *wifiPsName(wifi_ps_type_t t);
const char *wifiPsEffective();
void applyWifiPowerSave();
bool pairingOpen();
String pairingLink();
bool validCode(const String &c);

}  // namespace gateway
