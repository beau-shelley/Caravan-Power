// IBC water tank level sensor.
//
// Every READ_EVERY_S seconds: 7 pings of the AJ-SR04M (trigger/echo mode,
// the factory default), take the median, and put the distance in a Bluetooth
// advert (see IbcLevel.h). The advert repeats about once a second until the
// next reading, so the hub catches it even with a busy radio. Broadcast only:
// nothing connects, nothing to pair, nothing to set up here. The tank size
// and empty/full distances are set on the phone (Admin > IBC tank).
//
// Stability: a task watchdog restarts the board if anything hangs, and it
// restarts itself once a day anyway (it has nothing to remember).
#include <Arduino.h>
#include <NimBLEDevice.h>
#include <esp_task_wdt.h>

#include "IbcLevel.h"

#ifndef PIN_TRIG
#define PIN_TRIG 26
#endif
#ifndef PIN_ECHO
#define PIN_ECHO 27
#endif
#ifndef PIN_LED
#define PIN_LED 2
#endif

namespace {
constexpr uint8_t READ_EVERY_S = 10;
constexpr int PINGS = 7;
constexpr uint32_t ECHO_TIMEOUT_US = 40000;  // ~6.8 m round trip; the sensor gives up near 6 m
constexpr uint16_t BLIND_MM = 30;            // closer than this is noise (Beau's bench test 2026-12-18: it reads right up to the face)
constexpr uint32_t DAILY_RESTART_MS = 24UL * 3600 * 1000;

NimBLEAdvertising *gAdv = nullptr;
cv::IbcAdvert gAd;

// One ping. Returns mm, or 0 for no usable echo.
uint16_t ping() {
  digitalWrite(PIN_TRIG, LOW);
  delayMicroseconds(5);
  digitalWrite(PIN_TRIG, HIGH);
  delayMicroseconds(20);  // AJ-SR04M wants >= 10 us; some batches need longer
  digitalWrite(PIN_TRIG, LOW);
  uint32_t us = pulseIn(PIN_ECHO, HIGH, ECHO_TIMEOUT_US);
  if (!us) return 0;
  // Speed of sound ~343 m/s at 20 C: mm = us * 0.343 / 2. (About 1.7 % per
  // 10 C off that, i.e. a couple of cm on a full IBC: fine for a water tank.)
  uint32_t mm = us * 343UL / 2000UL;
  if (mm < BLIND_MM || mm > 6000) return 0;
  return (uint16_t)mm;
}

// Median of the good pings; 0 if fewer than half came back.
uint16_t measure() {
  uint16_t v[PINGS];
  int n = 0;
  for (int i = 0; i < PINGS; i++) {
    uint16_t mm = ping();
    if (mm) v[n++] = mm;
    delay(70);  // let the last echo die away (the probe rings in a closed tank)
  }
  if (n < (PINGS + 1) / 2) return 0;
  for (int i = 1; i < n; i++)
    for (int j = i; j > 0 && v[j] < v[j - 1]; j--) std::swap(v[j], v[j - 1]);
  return v[n / 2];
}

void publish() {
  uint8_t mfg[cv::IBC_MFG_LEN];
  cv::ibcEncode(gAd, mfg);
  NimBLEAdvertisementData d;
  d.setFlags(BLE_HS_ADV_F_DISC_GEN | BLE_HS_ADV_F_BREDR_UNSUP);
  d.setName("IBC Level");
  d.setManufacturerData(std::string((const char *)mfg, sizeof(mfg)));
  if (gAdv->isAdvertising()) gAdv->stop();
  gAdv->setAdvertisementData(d);
  gAdv->start();
}
}  // namespace

void setup() {
  Serial.begin(115200);
  delay(200);
  Serial.println("\n=== IBC tank sensor ===");
  pinMode(PIN_TRIG, OUTPUT);
  digitalWrite(PIN_TRIG, LOW);
  pinMode(PIN_ECHO, INPUT);
  pinMode(PIN_LED, OUTPUT);

#if ESP_IDF_VERSION_MAJOR >= 5
  esp_task_wdt_config_t wdt = {};
  wdt.timeout_ms = 30000;
  wdt.trigger_panic = true;
  esp_task_wdt_reconfigure(&wdt);
#else
  esp_task_wdt_init(30, true);
#endif
  esp_task_wdt_add(nullptr);

  NimBLEDevice::init("IBC Level");
  NimBLEDevice::setPower(ESP_PWR_LVL_P9);  // most range: it's on mains/12 V power
  gAdv = NimBLEDevice::getAdvertising();
  gAdv->setAdvertisementType(BLE_GAP_CONN_MODE_NON);  // broadcast only, nobody can connect
  gAdv->setMinInterval(1600);  // 1 s (0.625 ms units)
  gAdv->setMaxInterval(1760);  // 1.1 s
  gAd.everyS = READ_EVERY_S;
  gAd.flags = cv::IBC_FLAG_NO_ECHO;  // until the first reading
  publish();
}

void loop() {
  static uint32_t next = 0;
  uint32_t now = millis();
  esp_task_wdt_reset();
  if ((int32_t)(now - next) >= 0) {
    next = now + READ_EVERY_S * 1000UL;
    uint16_t mm = measure();
    gAd.seq++;
    gAd.distMm = mm;
    gAd.flags = mm ? 0 : cv::IBC_FLAG_NO_ECHO;
    publish();
    Serial.printf("[ibc] #%u %s %u mm\n", gAd.seq, mm ? "distance" : "NO ECHO", mm);
    digitalWrite(PIN_LED, HIGH);  // short blink per reading: alive
    delay(mm ? 30 : 300);         // long blink: no echo (check the probe/wiring)
    digitalWrite(PIN_LED, LOW);
  }
  if (now > DAILY_RESTART_MS) ESP.restart();
  delay(50);
}
