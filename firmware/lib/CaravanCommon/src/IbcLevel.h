// IBC water tank on Beau's block: an AJ-SR04M ultrasonic sensor on a spare
// ESP32 (firmware/ibc-sensor) measures the distance down to the water and
// broadcasts it in a Bluetooth advert. The hub listens; the tank only shows
// while those adverts are heard (the caravan is at the block). There is no
// pairing and no offline alert: out of range simply means "away".
//
// Advert manufacturer data (company id 0xFFFF = "no company", for testing and
// private use), little endian:
//   FF FF  'I' 'B' 'C'  ver(1)  seq  dist_mm(u16)  flags  every_s
//   flags bit0 = no echo (sensor fault, or nothing in range)
// Portable (no Arduino deps): used by the sensor, the hub and the host tests.
#pragma once
#include <cstddef>
#include <cstdint>

namespace cv {

constexpr uint16_t IBC_COMPANY = 0xFFFF;
constexpr uint8_t IBC_VERSION = 1;
constexpr size_t IBC_MFG_LEN = 12;
constexpr uint8_t IBC_FLAG_NO_ECHO = 0x01;

struct IbcAdvert {
  uint8_t seq = 0;
  uint16_t distMm = 0;
  uint8_t flags = 0;
  uint8_t everyS = 10;  // how often the sensor sends a new reading
  bool noEcho() const { return flags & IBC_FLAG_NO_ECHO; }
};

// Builds the manufacturer data (IBC_MFG_LEN bytes, company id first).
void ibcEncode(const IbcAdvert &a, uint8_t out[IBC_MFG_LEN]);
// mfg = manufacturer data incl. the company id. False if it isn't ours.
bool ibcDecode(const uint8_t *mfg, size_t len, IbcAdvert &out);

// Tank calibration, set on the phone (Admin > IBC tank).
// emptyMm: sensor to the bottom (distance read when the tank is empty).
// fullMm:  sensor to the water when full. Beau's AJ-SR04M reads right up to
//          its face on the bench (2026-12-18), so no 25 cm blind zone; 5 cm minimum.
struct IbcCal {
  uint16_t emptyMm = 1250;
  uint16_t fullMm = 100;
  uint16_t litres = 1000;
};
constexpr uint16_t IBC_MIN_MM = 50, IBC_MAX_MM = 4500;
bool ibcCalValid(const IbcCal &c);
// 0..100 %, clamped. IBCs are straight-sided, so level is linear in volume.
float ibcPercent(const IbcCal &c, uint16_t distMm);

}  // namespace cv
