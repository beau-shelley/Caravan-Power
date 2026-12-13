#include "IbcRx.h"

#include "Ble.h"

namespace hub {

IbcRx gIbc;

namespace {
// Gone after 3 missed readings, and never sooner than 90 s (a few lost
// packets at the edge of range shouldn't make the tile blink).
constexpr uint32_t MIN_GONE_MS = 90000;

portMUX_TYPE gLock = portMUX_INITIALIZER_UNLOCKED;
cv::IbcAdvert gLast;
uint32_t gLastMs = 0;  // 0 = never heard
uint8_t gLastSeq = 0;
float gAvgMm = 0;      // smoothed distance (ripples, a splash from the filler)
bool gHaveAvg = false;

void onAdvert(const ble::Advert &a) {
  cv::IbcAdvert ad;
  if (!a.mfg || !cv::ibcDecode(a.mfg, a.mfgLen, ad)) return;
  portENTER_CRITICAL(&gLock);
  bool fresh = !gLastMs || ad.seq != gLastSeq;  // the same reading is re-sent every second
  if (fresh && !ad.noEcho()) {
    if (!gHaveAvg || !gLastMs || millis() - gLastMs > MIN_GONE_MS) gAvgMm = ad.distMm;
    else gAvgMm += (ad.distMm - gAvgMm) * 0.3f;
    gHaveAvg = true;
  }
  gLast = ad;
  gLastSeq = ad.seq;
  gLastMs = millis();
  portEXIT_CRITICAL(&gLock);
}
}  // namespace

void IbcRx::begin() {
  ble::begin();
  ble::addListener(onAdvert);
  ble::keepScanning();
}

void IbcRx::poll(cv::State &s, const cv::IbcCal &cal) {
  portENTER_CRITICAL(&gLock);
  cv::IbcAdvert ad = gLast;
  uint32_t last = gLastMs;
  float avg = gAvgMm;
  bool haveAvg = gHaveAvg;
  portEXIT_CRITICAL(&gLock);

  uint32_t goneMs = (uint32_t)ad.everyS * 3000UL;
  if (goneMs < MIN_GONE_MS) goneMs = MIN_GONE_MS;
  cv::Ibc &x = s.ibc;
  bool wasOnline = x.online;
  if (!last || millis() - last > goneMs) {
    if (wasOnline) Serial.println("[ibc] sensor out of range");
    x = cv::Ibc();
    return;
  }
  if (!wasOnline) Serial.printf("[ibc] sensor in range (%u mm)\n", ad.distMm);
  x.online = true;
  x.noEcho = ad.noEcho() || !haveAvg;
  x.distMm = x.noEcho ? 0 : (uint16_t)(avg + 0.5f);
  x.pct = x.noEcho ? 0 : cv::ibcPercent(cal, x.distMm);
  x.litres = (uint16_t)(x.pct * cal.litres / 100.0f + 0.5f);
}

}  // namespace hub
