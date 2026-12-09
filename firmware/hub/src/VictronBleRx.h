// Receives Victron Instant Readout broadcasts from the SmartSolar controllers
// and a SmartShunt - no cables, no pairing, VictronConnect keeps working.
#pragma once
#include <Arduino.h>
#include "CaravanModel.h"
#include "VictronBle.h"

namespace hub {

class VictronBleRx {
 public:
  void begin();
  // keyHex: 32 hex chars from VictronConnect. addr optional ("" = match by key).
  bool setDevice(int i, const char *addr, const char *keyHex);
  void poll(int i, cv::Solar &out);  // copies fresh data; offline after 30 s silence
  // SmartShunt (battery monitor record). "" key = none.
  bool setShunt(const char *addr, const char *keyHex);
  // Latest SmartShunt reading if one came in the last 15 s. seq goes up with
  // every new packet, so a caller can tell a new reading from the same one.
  bool pollShunt(cv::VictronBattery &out, uint32_t &seq);
  void resetDaily();                 // peak power is tracked here, reset at midnight
  String seen() const;               // JSON list of Victron devices in range
};

extern VictronBleRx gVictronBle;

}  // namespace hub
