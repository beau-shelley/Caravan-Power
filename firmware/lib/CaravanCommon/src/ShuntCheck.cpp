#include "ShuntCheck.h"

#include <cmath>

namespace cv {

bool ShuntCheck::update(float batA, float bmproSolarA, float victronA, uint32_t nowMs) {
  if (bmproSolarA < 0 || victronA < cfg_.minVictronA) {
    sinceMs_ = 0;  // can't tell: keep the last verdict
    return false;
  }
  float gap = std::fabs(batA - bmproSolarA);
  bool against = blind_ ? gap > cfg_.okGapA : gap < cfg_.blindGapA;
  if (!against) {
    sinceMs_ = 0;
    return false;
  }
  if (!sinceMs_) sinceMs_ = nowMs ? nowMs : 1;
  if (nowMs - sinceMs_ < (blind_ ? cfg_.okMs : cfg_.blindMs)) return false;
  blind_ = !blind_;
  sinceMs_ = 0;
  return true;
}

}  // namespace cv
