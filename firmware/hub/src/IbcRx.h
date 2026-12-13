// IBC water tank sensor on the block (firmware/ibc-sensor), heard over
// Bluetooth. Passive listening only: shows the tank while its adverts arrive,
// and drops it (no alert) once they stop, i.e. when the van leaves the block.
#pragma once
#include <Arduino.h>
#include "CaravanModel.h"

namespace hub {

class IbcRx {
 public:
  void begin();
  void poll(cv::State &s, const cv::IbcCal &cal);
};

extern IbcRx gIbc;

}  // namespace hub
