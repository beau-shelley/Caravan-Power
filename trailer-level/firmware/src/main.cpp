// Trailer level dongle.
//
// ESP32-C3 SuperMini + MPU-6050 in a small case on a USB-A plug. It only takes
// power from the USB port. The Trailer Level app (or web/trailer-level.html) connects
// over Bluetooth, shows the bubble and wheel/hitch heights, and sends the
// "Set level" / "Learn front" commands.
//
// The calibration (which way is level and which way is the front, plus the
// trailer's dimensions) is stored in flash (NVS) and survives unplugging.
// It is only written when you press a button on the phone, never in normal
// running, and NVS keeps the old copy until the new one is fully written, so
// pulling the plug mid-save can't corrupt it.
#include <Arduino.h>
#include <NimBLEDevice.h>
#include <Preferences.h>
#include <Wire.h>
#include <esp_task_wdt.h>

#include "Leveling.h"

// ------------------------------------------------------------------ pins
#if CONFIG_IDF_TARGET_ESP32C3
// ESP32-C3 SuperMini. GPIO 2, 8 and 9 are boot-strapping pins, so the sensor uses 5/6.
static constexpr int PIN_SDA = 5;
static constexpr int PIN_SCL = 6;
static constexpr int PIN_LED = 8;  // blue LED
static constexpr bool LED_ON = LOW;
static constexpr esp_power_level_t TX_POWER = ESP_PWR_LVL_P18;  // +18 dBm
#else
// Classic ESP32 DevKit (WROOM-32, 30 pin): standard I2C pins, better PCB antenna.
static constexpr int PIN_SDA = 21;
static constexpr int PIN_SCL = 22;
static constexpr int PIN_LED = 2;  // blue LED
static constexpr bool LED_ON = HIGH;
static constexpr esp_power_level_t TX_POWER = ESP_PWR_LVL_P9;   // +9 dBm, the classic ESP32's maximum
#endif

// Bluetooth service, used by the Trailer Level app and web/trailer-level.html. Different from the
// caravan hub's level service so the two never get mixed up.
static const char *SVC = "8d5c0101-6b0e-4e4f-9c6a-2f1c7a4e0001";
static const char *DATA = "8d5c0102-6b0e-4e4f-9c6a-2f1c7a4e0001";  // read/notify
static const char *CMD = "8d5c0103-6b0e-4e4f-9c6a-2f1c7a4e0001";   // write

// ------------------------------------------------------------------ settings (NVS)
struct Settings {
  uint32_t magic = kMagic;
  cv::LevelCal cal;
  uint16_t trackMm = 1600;   // wheel centre to centre
  uint16_t hitchMm = 3000;   // axle to coupling / jockey wheel
  static constexpr uint32_t kMagic = 0x544C5631;  // "TLV1"
};
static Settings gSet;
static Preferences gPrefs;

static void loadSettings() {
  Settings s;
  gPrefs.begin("tlevel", true);
  size_t n = gPrefs.getBytes("set", &s, sizeof(s));
  gPrefs.end();
  if (n == sizeof(s) && s.magic == Settings::kMagic) gSet = s;
  Serial.printf("[cal] %s (level %s, front %s)\n", n ? "loaded" : "defaults",
                gSet.cal.zeroed ? "set" : "not set", gSet.cal.fwdLearned ? "learned" : "not learned");
}

static void saveSettings() {
  gPrefs.begin("tlevel", false);
  gPrefs.putBytes("set", &gSet, sizeof(gSet));
  gPrefs.end();
}

// ------------------------------------------------------------------ MPU-6050
static uint8_t gAddr = 0;

static bool regWrite(uint8_t reg, uint8_t val) {
  Wire.beginTransmission(gAddr);
  Wire.write(reg);
  Wire.write(val);
  return Wire.endTransmission() == 0;
}

static bool sensorBegin() {
  gAddr = 0;
  for (uint8_t a : {(uint8_t)0x68, (uint8_t)0x69}) {
    Wire.beginTransmission(a);
    if (Wire.endTransmission() == 0) { gAddr = a; break; }
  }
  if (!gAddr) return false;
  bool ok = regWrite(0x6B, 0x01)      // wake up, PLL clock
            && regWrite(0x6C, 0x07)   // gyro off: only the accelerometer is needed
            && regWrite(0x1A, 0x05)   // ~10 Hz low-pass: ignores knocks and people walking
            && regWrite(0x1C, 0x00)   // +/-2 g
            && regWrite(0x19, 9);     // 100 Hz
  if (!ok) gAddr = 0;
  return ok;
}

static bool readAccel(cv::Vec3 &a) {
  Wire.beginTransmission(gAddr);
  Wire.write(0x3B);
  if (Wire.endTransmission(false) != 0) return false;
  if (Wire.requestFrom((int)gAddr, 6) != 6) return false;
  int16_t v[3];
  for (auto &x : v) x = (int16_t)((Wire.read() << 8) | Wire.read());
  if (v[0] == 0 && v[1] == 0 && v[2] == 0) return false;  // sensor reset / bus glitch
  a = {(float)v[0], (float)v[1], (float)v[2]};
  return true;
}

// ------------------------------------------------------------------ Bluetooth
static NimBLECharacteristic *gData = nullptr;
static volatile bool gConnected = false;
// Commands arrive on the Bluetooth task; they are run on loop().
static volatile uint8_t gCmd = 0;  // 1 zero, 2 front, 3 reset, 4 dims
static volatile uint16_t gCmdTrack = 0, gCmdHitch = 0;

class ServerCb : public NimBLEServerCallbacks {
  void onConnect(NimBLEServer *) override { gConnected = true; }
  void onDisconnect(NimBLEServer *) override { gConnected = false; }
};

class CmdCb : public NimBLECharacteristicCallbacks {
  void onWrite(NimBLECharacteristic *c) override {
    std::string v = c->getValue();
    if (v == "zero") gCmd = 1;
    else if (v == "front") gCmd = 2;
    else if (v == "reset") gCmd = 3;
    else if (v.rfind("dims:", 0) == 0) {  // "dims:1600,3000"
      unsigned t = 0, h = 0;
      if (sscanf(v.c_str() + 5, "%u,%u", &t, &h) == 2) {
        gCmdTrack = t;
        gCmdHitch = h;
        gCmd = 4;
      }
    }
  }
};

static void bleBegin() {
  // Each dongle gets its own name ("Trailer Level 3F2A", from its chip ID) so
  // the app can tell several nearby ones apart.
  uint64_t mac = ESP.getEfuseMac();
  char name[24];
  snprintf(name, sizeof(name), "Trailer Level %02X%02X", (unsigned)((mac >> 32) & 0xFF), (unsigned)((mac >> 40) & 0xFF));
  NimBLEDevice::init(name);
  // Full power: the phone may be in the car's cab with the sensor at the back
  // of the trailer. Costs ~20 mA more from the USB port.
  NimBLEDevice::setPower(TX_POWER, ESP_BLE_PWR_TYPE_DEFAULT);
  NimBLEDevice::setPower(TX_POWER, ESP_BLE_PWR_TYPE_ADV);
  NimBLEDevice::setPower(TX_POWER, ESP_BLE_PWR_TYPE_SCAN);
  // The app asks for the BLE 5 long-range (Coded) radio mode once connected if
  // the phone supports it. The C3 accepts it; the classic ESP32 (Bluetooth 4.2)
  // just stays on the normal mode, which the app handles.
  NimBLEServer *srv = NimBLEDevice::createServer();
  srv->setCallbacks(new ServerCb());
  srv->advertiseOnDisconnect(true);
  NimBLEService *svc = srv->createService(SVC);
  gData = svc->createCharacteristic(DATA, NIMBLE_PROPERTY::READ | NIMBLE_PROPERTY::NOTIFY);
  svc->createCharacteristic(CMD, NIMBLE_PROPERTY::WRITE)->setCallbacks(new CmdCb());
  svc->start();
  NimBLEAdvertising *adv = NimBLEDevice::getAdvertising();
  adv->addServiceUUID(SVC);
  adv->setScanResponse(true);  // name goes in the scan response
  adv->start();
}

// ------------------------------------------------------------------ state
enum CalMode : uint8_t { CAL_NONE, CAL_ZERO, CAL_FRONT };
static CalMode gCal = CAL_NONE;
static double gSx, gSy, gSz;
static int gCalN = 0;
static cv::Vec3 gF;  // filtered accel
static bool gPrimed = false, gSensorOk = false;
static uint32_t gLastSample = 0, gLastNotify = 0, gLastRetry = 0;

static void startCal(CalMode m) {
  if (m == CAL_FRONT && !gSet.cal.zeroed) return;  // phone shows "set level first"
  gCal = m;
  gSx = gSy = gSz = 0;
  gCalN = 0;
}

static void finishCal() {
  cv::Vec3 avg{(float)(gSx / gCalN), (float)(gSy / gCalN), (float)(gSz / gCalN)};
  bool changed = true;
  if (gCal == CAL_ZERO) cv::levelSetZero(gSet.cal, avg);
  else changed = cv::levelLearnFront(gSet.cal, avg);
  gCal = CAL_NONE;
  if (changed) saveSettings();
  Serial.printf("[cal] %s\n", changed ? "saved" : "front not lifted enough");
}

static void runCommand() {
  uint8_t c = gCmd;
  if (!c) return;
  gCmd = 0;
  if (c == 1) startCal(CAL_ZERO);
  else if (c == 2) startCal(CAL_FRONT);
  else if (c == 3) {
    gSet.cal = cv::LevelCal();
    saveSettings();
  } else if (c == 4) {
    if (gCmdTrack >= 500 && gCmdTrack <= 4000) gSet.trackMm = gCmdTrack;
    if (gCmdHitch >= 300 && gCmdHitch <= 15000) gSet.hitchMm = gCmdHitch;
    saveSettings();
  }
}

// 9-byte packet, same layout as the caravan level page:
//   int16 pitch*100, int16 roll*100, uint8 flags (1 sensor ok, 2 level set,
//   4 front learned, 8 calibrating), uint16 track mm, uint16 hitch mm (LE).
static void notify() {
  float pitch = 0, roll = 0;
  if (gSensorOk && gPrimed) {
    cv::LevelAngles a = cv::levelCompute(gSet.cal, gF);
    pitch = constrain(a.pitchDeg, -300.0f, 300.0f);
    roll = constrain(a.rollDeg, -300.0f, 300.0f);
  }
  int16_t p = (int16_t)lroundf(pitch * 100), r = (int16_t)lroundf(roll * 100);
  uint8_t flags = (gSensorOk && gPrimed ? 1 : 0) | (gSet.cal.zeroed ? 2 : 0) | (gSet.cal.fwdLearned ? 4 : 0) |
                  (gCal != CAL_NONE ? 8 : 0);
  uint8_t b[9] = {(uint8_t)p, (uint8_t)(p >> 8), (uint8_t)r, (uint8_t)(r >> 8), flags,
                  (uint8_t)gSet.trackMm, (uint8_t)(gSet.trackMm >> 8), (uint8_t)gSet.hitchMm,
                  (uint8_t)(gSet.hitchMm >> 8)};
  gData->setValue(b, sizeof(b));
  if (gConnected) gData->notify();
}

// LED: short blink every 2 s while waiting for a phone, steady when connected,
// fast blink if the sensor isn't answering.
static void led(uint32_t now) {
  bool on;
  if (!gSensorOk) on = (now / 150) % 2;
  else if (gConnected) on = true;
  else on = (now % 2000) < 60;
  digitalWrite(PIN_LED, on ? LED_ON : !LED_ON);
}

void setup() {
  pinMode(PIN_LED, OUTPUT);
  digitalWrite(PIN_LED, !LED_ON);
  Serial.begin(115200);
#if ARDUINO_USB_CDC_ON_BOOT
  Serial.setTxTimeoutMs(0);  // never wait for a PC: it's usually on a power-only plug
#endif
  esp_task_wdt_init(10, true);  // restart if anything ever hangs
  esp_task_wdt_add(nullptr);
  loadSettings();
  Wire.begin(PIN_SDA, PIN_SCL, 100000);
  Wire.setTimeOut(20);
  gSensorOk = sensorBegin();
  Serial.printf("[level] MPU-6050 %s\n", gSensorOk ? "found" : "NOT FOUND");
  bleBegin();
}

void loop() {
  esp_task_wdt_reset();
  uint32_t now = millis();
  runCommand();
  led(now);

  if (!gSensorOk) {
    if (now - gLastRetry > 2000) {  // loose wire / sensor restarted: keep trying
      gLastRetry = now;
      gSensorOk = sensorBegin();
      gPrimed = false;
    }
  } else if (now - gLastSample >= 10) {  // 100 Hz
    gLastSample = now;
    cv::Vec3 a;
    if (!readAccel(a)) {
      gSensorOk = false;
      gCal = CAL_NONE;
    } else {
      if (gCal != CAL_NONE) {  // 2 s average for calibration
        gSx += a.x;
        gSy += a.y;
        gSz += a.z;
        if (++gCalN >= 200) finishCal();
      }
      if (!gPrimed) {
        gF = a;
        gPrimed = true;
      } else {  // ~0.5 s smoothing
        gF.x += (a.x - gF.x) * 0.02f;
        gF.y += (a.y - gF.y) * 0.02f;
        gF.z += (a.z - gF.z) * 0.02f;
      }
    }
  }

  if (now - gLastNotify >= 200) {  // 5 Hz to the phone
    gLastNotify = now;
    notify();
  }
  delay(2);
}
