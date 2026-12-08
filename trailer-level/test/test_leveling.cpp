// Host test for the trailer level maths: sensor mounted at a random angle
// (as it will be, sticking out of whatever USB port the trailer has).
//   g++ -std=c++17 -I firmware/lib/Leveling test/test_leveling.cpp firmware/lib/Leveling/Leveling.cpp && ./a.out
#include <cmath>
#include <cstdio>
#include <cstdlib>

#include "Leveling.h"

using cv::Vec3;
static int fails = 0;
static void near(float a, float b, float tol, const char *what) {
  if (std::fabs(a - b) > tol) {
    std::printf("FAIL %s: %.3f vs %.3f\n", what, a, b);
    fails++;
  }
}
static const float D = 3.14159265f / 180;

// Rotation from trailer frame (x fwd, y left, z up) to sensor frame.
struct Mat { float m[3][3]; };
static Mat rot(float ax, float ay, float az) {
  float cx = cosf(ax), sx = sinf(ax), cy = cosf(ay), sy = sinf(ay), cz = cosf(az), sz = sinf(az);
  return {{{cz * cy, cz * sy * sx - sz * cx, cz * sy * cx + sz * sx},
           {sz * cy, sz * sy * sx + cz * cx, sz * sy * cx - cz * sx},
           {-sy, cy * sx, cy * cx}}};
}
static Vec3 mul(const Mat &r, Vec3 v) {
  return {r.m[0][0] * v.x + r.m[0][1] * v.y + r.m[0][2] * v.z, r.m[1][0] * v.x + r.m[1][1] * v.y + r.m[1][2] * v.z,
          r.m[2][0] * v.x + r.m[2][1] * v.y + r.m[2][2] * v.z};
}
// Accelerometer reading (reaction to gravity, points "up") for a trailer
// pitched (front up +) and rolled (left up +).
static Vec3 reading(const Mat &mount, float pitchDeg, float rollDeg) {
  Vec3 up{-tanf(pitchDeg * D), -tanf(rollDeg * D), 1};  // trailer's view of world-up
  float l = std::sqrt(up.x * up.x + up.y * up.y + up.z * up.z);
  return mul(mount, {up.x / l * 16384, up.y / l * 16384, up.z / l * 16384});
}

int main() {
  std::srand(7);
  for (int i = 0; i < 200; i++) {
    Mat m = rot((std::rand() % 360) * D, (std::rand() % 360) * D, (std::rand() % 360) * D);
    cv::LevelCal cal;
    cv::levelSetZero(cal, reading(m, 0, 0));
    if (!cv::levelLearnFront(cal, reading(m, 2, 0))) { std::printf("FAIL learn front\n"); fails++; }
    float p = (std::rand() % 120 - 60) / 10.0f, r = (std::rand() % 120 - 60) / 10.0f;
    cv::LevelAngles a = cv::levelCompute(cal, reading(m, p, r));
    near(a.pitchDeg, p, 0.05f, "pitch");
    near(a.rollDeg, r, 0.05f, "roll");
  }
  // Too small a lift is refused and leaves calibration alone.
  Mat m = rot(0.3f, 1.1f, 2.0f);
  cv::LevelCal cal;
  cv::levelSetZero(cal, reading(m, 0, 0));
  near(cv::levelLearnFront(cal, reading(m, 0.2f, 0)) ? 1 : 0, 0, 0, "tiny lift refused");
  std::printf(fails ? "%d FAILED\n" : "all passed\n", fails);
  return fails ? 1 : 0;
}
