// Is the BMPRO's battery current really coming from the BC300 shunt?
//
// With the shunt working, the BMPRO's battery current is the true net:
//   BMPRO solar + Victron solar (+ mains) - loads.
// If the BMPRO loses the shunt (BC300 Bluetooth link to the CommLink drops),
// it falls back to its own internal sensor, which only sees its own charger:
// the battery figure then sits on top of the BMPRO's solar input and never
// includes the Victron. Seen 2026-12-08: Trek3 battery 18.1 A = solar input
// 18.1 A while the Victron put 43.7 A in, so "load" came out at ~45 A.
//
// Test (only while a Victron charges >= minVictronA, so it can be told apart):
//   blind   if |battery - BMPRO solar| stays under blindGapA for blindMs
//   healthy if it stays over okGapA for okMs.
// In between (night, clouds) the last verdict holds.
#pragma once
#include <cstdint>

namespace cv {

struct ShuntCheckConfig {
  float minVictronA = 5;
  float blindGapA = 3;
  float okGapA = 5;
  uint32_t blindMs = 180000;
  uint32_t okMs = 60000;
};

class ShuntCheck {
 public:
  explicit ShuntCheck(const ShuntCheckConfig &c = ShuntCheckConfig()) : cfg_(c) {}
  // bmproSolarA < 0: unknown (no verdict change). Returns true when the
  // verdict changed this call.
  bool update(float batA, float bmproSolarA, float victronA, uint32_t nowMs);
  bool blind() const { return blind_; }
  void set(bool blind) {
    blind_ = blind;
    sinceMs_ = 0;
  }

 private:
  ShuntCheckConfig cfg_;
  bool blind_ = false;
  uint32_t sinceMs_ = 0;  // when the opposite evidence started (0 = none)
};

}  // namespace cv
