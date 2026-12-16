#include "VictronBleRx.h"

#include <NimBLEDevice.h>
#include "BleCompat.h"

#include "Ble.h"
#include "BleTag.h"
#include "VictronBle.h"

namespace hub {

VictronBleRx gVictronBle;

namespace {
struct Slot {
  bool configured = false;
  char addr[18] = {};
  uint8_t key[16] = {};
  cv::Solar solar;
  uint32_t lastMs = 0;
  uint32_t packets = 0;
  uint32_t lastLogMs = 0;
};
Slot gSlots[cv::NUM_SOLAR];

struct ShuntSlot {
  bool configured = false;
  char addr[18] = {};
  uint8_t key[16] = {};
  cv::VictronBattery bat;
  uint32_t lastMs = 0;
  uint32_t packets = 0;
  uint32_t lastLogMs = 0;
  uint32_t maxGapMs = 0;   // longest silence since the last log line
  uint32_t logPackets = 0; // packets at the last log line
};
ShuntSlot gShunt;
// No SmartShunt packet for this long = battery offline ("--"). Same as the
// solar controllers: the scan only listens part of the time (Wi-Fi shares the
// radio, and BMPRO/heater connects pause it), so gaps of 10-20 s happen and
// 15 s made the battery flicker offline.
constexpr uint32_t SHUNT_STALE_MS = 30000;
constexpr int8_t SHUNT_SLOT = cv::NUM_SOLAR;  // "slot" in victron_seen

struct SeenDev {
  char addr[18];
  uint16_t model;
  uint8_t record;
  int rssi;
  int8_t slot;
  uint32_t lastMs;
  uint32_t hintMs;  // last "key doesn't match" log line
};
constexpr int MAX_SEEN = 8;
SeenDev gSeen[MAX_SEEN];
int gSeenCount = 0;
portMUX_TYPE gLock = portMUX_INITIALIZER_UNLOCKED;

void onAdvert(const ble::Advert &a) {
  if (!a.mfg) return;
  cv::VictronAdvert adv;
  if (!cv::victronParseAdvert(a.mfg, a.mfgLen, adv)) return;
  const char *addr = a.addr;  // lower-case aa:bb:...

  int8_t matched = -1;
  if (adv.record == cv::VREC_SOLAR_CHARGER) {
    for (int i = 0; i < cv::NUM_SOLAR; i++) {
      Slot &s = gSlots[i];
      if (!s.configured || adv.keyCheck != s.key[0]) continue;
      if (s.addr[0] && strcasecmp(s.addr, addr) != 0) continue;
      uint8_t dec[32];
      size_t n = 0;
      if (!cv::victronDecrypt(adv, s.key, dec, n)) continue;
      cv::Solar tmp;
      portENTER_CRITICAL(&gLock);
      tmp = s.solar;
      portEXIT_CRITICAL(&gLock);
      if (!cv::victronDecodeSolar(dec, n, tmp)) continue;
      // Sanity check guards against a 1-in-256 key-byte collision.
      if (tmp.batV < 8 || tmp.batV > 70) continue;
      portENTER_CRITICAL(&gLock);
      s.solar = tmp;
      s.lastMs = millis();
      s.packets++;
      portEXIT_CRITICAL(&gLock);
      matched = i;
      // Readings to the USB log every 10 s, so a van visit shows it working.
      if (!s.lastLogMs || millis() - s.lastLogMs >= 10000) {
        s.lastLogMs = millis();
        Serial.printf("[victron] solar %d %s: %.2f V %.1f A %.0f W, today %.2f kWh, state %u, rssi %d\n", i + 1,
                      addr, tmp.batV, tmp.batA, tmp.pvW, tmp.yieldTodayKwh, tmp.cs, a.rssi);
      }
      break;
    }
  }

  if (adv.record == cv::VREC_BATTERY_MONITOR && gShunt.configured && adv.keyCheck == gShunt.key[0] &&
      (!gShunt.addr[0] || !strcasecmp(gShunt.addr, addr))) {
    uint8_t dec[32];
    size_t n = 0;
    cv::VictronBattery b;
    if (cv::victronDecrypt(adv, gShunt.key, dec, n) && cv::victronDecodeBattery(dec, n, b) && b.v >= 8 &&
        b.v <= 70) {
      uint32_t now = millis();
      portENTER_CRITICAL(&gLock);
      if (gShunt.lastMs && now - gShunt.lastMs > gShunt.maxGapMs) gShunt.maxGapMs = now - gShunt.lastMs;
      gShunt.bat = b;
      gShunt.lastMs = now;
      gShunt.packets++;
      portEXIT_CRITICAL(&gLock);
      matched = SHUNT_SLOT;
      // Once a minute: the reading, plus how many packets got through and the
      // longest silence, so a USB log shows how close it came to dropping out.
      if (!gShunt.lastLogMs || now - gShunt.lastLogMs >= 60000) {
        Serial.printf("[victron] shunt %s: %.2f V %.2f A, %.1f%%, %ld min left, rssi %d, %lu packets, longest gap %lu s\n",
                      addr, b.v, b.a, b.soc, (long)b.ttgMin, a.rssi,
                      (unsigned long)(gShunt.packets - gShunt.logPackets), (unsigned long)(gShunt.maxGapMs / 1000));
        gShunt.lastLogMs = now;
        gShunt.logPackets = gShunt.packets;
        gShunt.maxGapMs = 0;
      }
    }
  }

  // Remember Victron devices in range (helps finding addresses during setup).
  portENTER_CRITICAL(&gLock);
  int idx = -1;
  for (int i = 0; i < gSeenCount; i++)
    if (!strcmp(gSeen[i].addr, addr)) idx = i;
  if (idx < 0 && gSeenCount < MAX_SEEN) idx = gSeenCount++;
  if (idx >= 0) {
    strncpy(gSeen[idx].addr, addr, 17);
    gSeen[idx].addr[17] = 0;
    gSeen[idx].model = adv.model;
    gSeen[idx].record = adv.record;
    gSeen[idx].rssi = a.rssi;
    bool fresh = gSeen[idx].lastMs == 0;
    if (fresh) gSeen[idx].hintMs = 0;
    if (matched >= 0 || fresh) gSeen[idx].slot = matched;
    gSeen[idx].lastMs = millis();
  }
  // Heard a Victron that no saved key opens: say so once a minute, with the
  // first key byte it expects (handy for spotting a mistyped key).
  bool hint = false;
  if (matched < 0 && idx >= 0 && (!gSeen[idx].hintMs || millis() - gSeen[idx].hintMs >= 60000)) {
    gSeen[idx].hintMs = millis();
    hint = true;
  }
  portEXIT_CRITICAL(&gLock);
  if (hint)
    Serial.printf("[victron] %s (%s, model 0x%04X) heard, but no saved key matches - its key starts with %02x. "
                  "Enter it on the phone: Setup > Victron solar controllers\n",
                  addr, cv::victronRecordName(adv.record), adv.model, adv.keyCheck);
}
}  // namespace

void VictronBleRx::begin() {
  ble::begin();
  ble::addListener(onAdvert);
  ble::keepScanning();
  Serial.println("[victron] listening for Instant Readout broadcasts");
}

bool VictronBleRx::setDevice(int i, const char *addr, const char *keyHex) {
  if (i < 0 || i >= cv::NUM_SOLAR) return false;
  uint8_t key[16];
  bool ok = keyHex && keyHex[0] && cv::victronKeyFromHex(keyHex, key);
  portENTER_CRITICAL(&gLock);
  Slot &s = gSlots[i];
  s.configured = ok;
  if (ok) memcpy(s.key, key, 16);
  strncpy(s.addr, addr ? addr : "", 17);
  s.addr[17] = 0;
  s.lastMs = 0;
  portEXIT_CRITICAL(&gLock);
  return ok;
}

bool VictronBleRx::setShunt(const char *addr, const char *keyHex) {
  uint8_t key[16];
  bool ok = keyHex && keyHex[0] && cv::victronKeyFromHex(keyHex, key);
  portENTER_CRITICAL(&gLock);
  gShunt.configured = ok;
  if (ok) memcpy(gShunt.key, key, 16);
  strncpy(gShunt.addr, addr ? addr : "", 17);
  gShunt.addr[17] = 0;
  gShunt.lastMs = 0;
  portEXIT_CRITICAL(&gLock);
  return ok;
}

bool VictronBleRx::pollShunt(cv::VictronBattery &out, uint32_t &seq) {
  portENTER_CRITICAL(&gLock);
  bool fresh = gShunt.configured && gShunt.lastMs && millis() - gShunt.lastMs < SHUNT_STALE_MS;
  if (fresh) out = gShunt.bat;
  seq = gShunt.packets;
  portEXIT_CRITICAL(&gLock);
  return fresh;
}

void VictronBleRx::poll(int i, cv::Solar &out) {
  portENTER_CRITICAL(&gLock);
  const Slot &s = gSlots[i];
  bool fresh = s.lastMs && millis() - s.lastMs < 30000;
  if (fresh) out = s.solar;
  portEXIT_CRITICAL(&gLock);
  out.online = fresh;
}

void VictronBleRx::resetDaily() {
  portENTER_CRITICAL(&gLock);
  for (auto &s : gSlots) s.solar.maxWToday = 0;
  portEXIT_CRITICAL(&gLock);
}

String VictronBleRx::seen() const {
  SeenDev copy[MAX_SEEN];
  int n;
  portENTER_CRITICAL(&gLock);
  n = gSeenCount;
  memcpy(copy, gSeen, sizeof(copy));
  portEXIT_CRITICAL(&gLock);
  String out = "[";
  for (int i = 0; i < n; i++) {
    char buf[160];
    snprintf(buf, sizeof(buf),
             "%s{\"addr\":\"%s\",\"model\":\"0x%04X\",\"type\":\"%s\",\"rssi\":%d,\"slot\":%d,\"age\":%lu}",
             i ? "," : "", copy[i].addr, copy[i].model,
             copy[i].record == cv::VREC_SOLAR_CHARGER     ? "solar"
             : copy[i].record == cv::VREC_BATTERY_MONITOR ? "shunt"
                                                          : "other", copy[i].rssi, copy[i].slot,
             (unsigned long)((millis() - copy[i].lastMs) / 1000));
    out += buf;
  }
  return out + "]";
}

}  // namespace hub
