// Bluetooth thermometers (ThermoPro, Govee, Shelly BLU / BTHome, Xiaomi pvvx)
// for any of the inside / outside / fridge roles. Passive listening only.
#pragma once
#include <Arduino.h>
#include "CaravanModel.h"

namespace hub {

class BleTempRx {
 public:
  void begin();
  void poll(cv::State &s);   // fills roles configured as Bluetooth
  String seen() const;       // JSON list of thermometers in range
  // Silence after which a role counts as offline (fridge 30 min, others 2 min).
  static uint32_t staleMsFor(int role);
  // How long this sensor has broadcast exactly the same bytes (0 = unknown).
  // A healthy sensor's reading wobbles; a stuck one repeats itself.
  uint32_t unchangedMs(const char *addr) const;
};

extern BleTempRx gBleTemps;

}  // namespace hub
