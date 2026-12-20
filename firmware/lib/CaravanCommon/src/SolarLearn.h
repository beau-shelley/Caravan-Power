// Learns how much the panels really make for a given sun forecast, and works
// out how low the battery can go tonight and still be full by sunset tomorrow.
//
// Each day (sunrise to dusk at the van's location) the hub adds up:
//   - the solar harvest: every controller's charge into the battery (a Victron's
//     own "yield today" when it has one, the roof via the BMPRO is integrated),
//   - the daytime load (the hub's derived load current x battery volts),
//   - the battery % at sunrise and at dusk,
// and keeps it next to the day's sun forecast (Open-Meteo
// shortwave_radiation_sum, MJ/m2 on flat ground) in a small log in flash.
//
// From the log: ratio = Wh harvested per MJ/m2 of forecast sun (covers panel
// angle, shade, dirt, portables packed away...). Days the battery was full
// early are left out of the ratio (the controllers throttle back, so the
// yield looks low); days on shore power and days the hub missed part of are
// left out of both numbers.
//
// The mark: tomorrow's forecast x ratio x 85 % (forecast safety margin),
// minus the usual daytime load = what the sun can put back. As a % of the
// bank, 100 % minus that is "safe to drain to tonight" (never below 20 %).
// Until 3 good days are logged, a rough guess of the ratio is used.
//
// Portable (no Arduino deps): unit tested on the host (tests/test_common.cpp).
#pragma once
#include <cstddef>
#include <cstdint>
#include <ArduinoJson.h>

#include "CaravanModel.h"

namespace cv {

constexpr int SF_LOG_DAYS = 30;           // days kept in flash
constexpr int SF_RATIO_DAYS = 14;         // newest good days used for the ratio
constexpr int SF_LOAD_DAYS = 7;           // newest good days used for the daytime load
constexpr int SF_MIN_DAYS = 3;            // good days before the ratio is trusted
constexpr float SF_GUESS_WH_PER_MJ = 250; // rough start: ~1.5 kW of panels at ~60 % of flat-ground sun
constexpr float SF_GUESS_LOAD_WH = 800;   // daytime load until a day is logged
constexpr float SF_TRUST = 0.85f;         // only count on 85 % of the forecast
constexpr float SF_FLOOR_PCT = 20;        // never suggest running the bank below this
constexpr float SF_NOMINAL_V = 12.8f;     // LiFePO4 bank, Wh per Ah

enum SolarDayFlags : uint8_t {
  SD_FULL = 1,     // battery full more than 90 min before dusk: harvest held back, not used for the ratio
  SD_MAINS = 2,    // mains chargers ran (shore power): not used for either number
  SD_PARTIAL = 4,  // hub off / battery monitor quiet for more than 20 % of the day: not used
};

// One finished day in the log (12 bytes; stored as-is in flash).
struct SolarDay {
  uint16_t day = 0;       // local date, days since 1970-01-01
  uint16_t fc10 = 0;      // forecast sun x10 MJ/m2 (0 = no forecast that day)
  uint16_t harvWh = 0;    // solar into the battery
  uint16_t loadWh = 0;    // daytime load
  uint8_t soc0 = 255;     // % at sunrise (255 = no reading)
  uint8_t soc1 = 255;     // % at dusk
  uint8_t flags = 0;      // SolarDayFlags
  uint8_t pad = 0;
};
static_assert(sizeof(SolarDay) == 12, "flash layout");

// The day in progress (saved to flash now and then so a restart keeps it).
struct SolarToday {
  uint8_t ver = 1;
  bool active = false;     // between sunrise and dusk
  uint8_t soc0 = 255;
  uint8_t flags = 0;
  uint16_t day = 0;        // local date of this day
  uint16_t fc10 = 0;       // forecast used for this day
  uint16_t nextDay = 0;    // forecast for the next day, taken at dusk (day-ahead, what the mark was based on)
  uint16_t nextFc10 = 0;
  uint32_t startTs = 0;    // sunrise (unix)
  uint32_t lastTs = 0;     // last tick (unix)
  uint32_t coveredS = 0;   // seconds with a live battery reading
  uint32_t fullTs = 0;     // first time the battery was full today (0 = not yet)
  uint32_t mainsS = 0;     // seconds the mains chargers ran
  float slotWh[NUM_SOLAR] = {};  // integrated charge per controller
  float ytWh[NUM_SOLAR] = {};    // controller's own "yield today", once it has started today
  float loadWh = 0;
};

// SolarOutlook (what the app shows) is in CaravanModel.h, part of State.

class SolarLearn {
 public:
  enum : uint8_t { SAVE_TODAY = 1, SAVE_LOG = 2 };
  // Call about once a second with the live state (s.ts = unix time, s.tzOff,
  // s.wx), the van's location and the bank size. Returns what to save.
  uint8_t tick(const State &s, float lat, float lon, float capAh);

  SolarOutlook outlook() const { return out_; }
  const SolarToday &today() const { return td_; }
  void setToday(const SolarToday &t) { if (t.ver == 1) td_ = t; }

  // Log, oldest first.
  int count() const { return count_; }
  const SolarDay &day(int i) const { return log_[(head_ + i) % SF_LOG_DAYS]; }
  void add(const SolarDay &d);
  void clearLog() { count_ = head_ = 0; }

  // Flat copy for flash: count, then the days oldest first.
  size_t packLog(uint8_t *buf, size_t n) const;
  void unpackLog(const uint8_t *buf, size_t n);
  static constexpr size_t kLogBytes = 1 + SF_LOG_DAYS * sizeof(SolarDay);

  // Learned numbers from the log (also usable without a forecast).
  float ratio(uint8_t *days = nullptr) const;  // Wh per MJ/m2
  float loadWh() const;
  // The mark for a forecast of fcMJ on a bank of capAh.
  uint8_t markPct(float fcMJ, float capAh) const;

 private:
  SolarDay log_[SF_LOG_DAYS];
  uint8_t count_ = 0, head_ = 0;
  SolarToday td_;
  SolarOutlook out_;
  uint32_t lastSave_ = 0;
  void finish(const State &s);
  void updateOutlook(const State &s, bool night, float capAh);
};

// Phone alert when the battery runs down to the mark at night (e.g. aircon
// overnight): fires once when the % falls to the mark after sunset, re-arms
// once it is 3 % above the mark again or the sun is up.
struct MarkAlert {
  bool armed = true;
  enum Result : uint8_t { NONE = 0, FIRE = 1, REARM = 2 };
  Result check(const State &s) {
    const SolarOutlook &f = s.sf;
    bool watch = s.night && f.valid && f.markPct < 100 && s.bat.online;
    if (armed) {
      if (watch && s.bat.soc <= f.markPct) { armed = false; return FIRE; }
    } else if (!s.night || (f.valid && s.bat.online && s.bat.soc >= f.markPct + 3)) {
      armed = true;
      return REARM;
    }
    return NONE;
  }
};

// Forecast sun x10 for local date `day` from s.wx (0 = none).
uint16_t forecastFor(const State &s, uint16_t day);

// {"t":"sf_log","d":[[day,fc10,harvWh,loadWh,soc0,soc1,flags],...]} newest last
void solarLogToJson(const SolarLearn &l, JsonObject o);

}  // namespace cv
