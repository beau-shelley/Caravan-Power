#include "SolarLearn.h"

#include <cmath>
#include <cstring>

#include "Weather.h"

namespace cv {

static constexpr float kDuskDeg = -6;           // day ends at civil dusk (~25 min after sunset)
static constexpr float kLateStartDeg = 8;       // started later than this (hub was off at sunrise): partial day
static constexpr uint32_t kMaxGapS = 10;        // longer between ticks = the hub wasn't running
static constexpr uint32_t kFullEarlyS = 2 * 3600;  // full this long before dusk = harvest held back
static constexpr uint32_t kMainsS = 600;        // mains on for more than 10 min = shore power day
static constexpr uint32_t kSaveEveryS = 900;    // in-progress day to flash every 15 min

static uint16_t clampU16(float v) { return v <= 0 ? 0 : v >= 65535 ? 65535 : (uint16_t)std::lround(v); }
static uint8_t socByte(const State &s) {
  if (!s.bat.online) return 255;
  float p = s.bat.soc < 0 ? 0 : s.bat.soc > 100 ? 100 : s.bat.soc;
  return (uint8_t)std::lround(p);
}

uint16_t forecastFor(const State &s, uint16_t day) {
  if (!s.wx.valid || s.wx.updated < 1700000000) return 0;
  int idx = (int)day - (int)((int64_t)(s.wx.updated + s.tzOff) / 86400);
  if (idx < 0 || idx >= WX_DAYS) return 0;
  float mj = s.wx.day[idx].sunMJ;
  if (mj < 0) return 0;
  uint16_t v = clampU16(mj * 10);
  return v ? v : 1;  // 0 means "none"
}

void SolarLearn::add(const SolarDay &d) {
  if (count_ < SF_LOG_DAYS) {
    log_[(head_ + count_) % SF_LOG_DAYS] = d;
    count_++;
  } else {
    log_[head_] = d;
    head_ = (head_ + 1) % SF_LOG_DAYS;
  }
}

size_t SolarLearn::packLog(uint8_t *buf, size_t n) const {
  if (n < kLogBytes) return 0;
  memset(buf, 0, kLogBytes);
  buf[0] = count_;
  for (int i = 0; i < count_; i++) memcpy(buf + 1 + i * sizeof(SolarDay), &day(i), sizeof(SolarDay));
  return kLogBytes;
}

void SolarLearn::unpackLog(const uint8_t *buf, size_t n) {
  clearLog();
  if (n < 1) return;
  int c = buf[0];
  if (c > SF_LOG_DAYS || n < 1 + c * sizeof(SolarDay)) return;
  for (int i = 0; i < c; i++) {
    SolarDay d;
    memcpy(&d, buf + 1 + i * sizeof(SolarDay), sizeof(SolarDay));
    add(d);
  }
}

float SolarLearn::ratio(uint8_t *days) const {
  float h = 0, f = 0;
  int n = 0;
  for (int i = count_ - 1; i >= 0 && n < SF_RATIO_DAYS; i--) {
    const SolarDay &d = day(i);
    if (d.flags & (SD_FULL | SD_MAINS | SD_PARTIAL)) continue;
    if (d.fc10 < 10) continue;  // under 1 MJ/m2 (or none): too dark to learn from
    h += d.harvWh;
    f += d.fc10 / 10.0f;
    n++;
  }
  if (days) *days = (uint8_t)n;
  if (n < SF_MIN_DAYS || f <= 0) return SF_GUESS_WH_PER_MJ;
  return h / f;
}

float SolarLearn::loadWh() const {
  float sum = 0;
  int n = 0;
  for (int i = count_ - 1; i >= 0 && n < SF_LOAD_DAYS; i--) {
    const SolarDay &d = day(i);
    if (d.flags & (SD_MAINS | SD_PARTIAL)) continue;  // a full-early day still shows the load
    sum += d.loadWh;
    n++;
  }
  return n ? sum / n : SF_GUESS_LOAD_WH;
}

uint8_t SolarLearn::markPct(float fcMJ, float capAh) const {
  if (capAh < BAT_CAP_MIN_AH) capAh = BAT_CAP_DEFAULT_AH;
  float refillWh = fcMJ * ratio() * SF_TRUST - loadWh();
  float pct = 100 - refillWh / (capAh * SF_NOMINAL_V / 100);
  if (pct < SF_FLOOR_PCT) pct = SF_FLOOR_PCT;
  if (pct > 100) pct = 100;
  return (uint8_t)std::ceil(pct - 0.001f);
}

void SolarLearn::finish(const State &s) {
  SolarDay d;
  d.day = td_.day;
  d.fc10 = td_.fc10;
  float h = 0;
  for (int i = 0; i < NUM_SOLAR; i++) h += td_.slotWh[i] > td_.ytWh[i] ? td_.slotWh[i] : td_.ytWh[i];
  d.harvWh = clampU16(h);
  d.loadWh = clampU16(td_.loadWh);
  d.soc0 = td_.soc0;
  // Only a live reading at dusk on the same day counts as the dusk %.
  uint16_t today = (uint16_t)((int64_t)(s.ts + s.tzOff) / 86400);
  d.soc1 = today == td_.day ? socByte(s) : 255;
  d.flags = td_.flags;
  uint32_t end = td_.lastTs > td_.startTs ? td_.lastTs : td_.startTs;
  uint32_t window = end - td_.startTs;
  if (window < 3600 || td_.coveredS < window * 8 / 10 || today != td_.day) d.flags |= SD_PARTIAL;
  if (td_.mainsS > kMainsS) d.flags |= SD_MAINS;
  if (td_.fullTs && end > td_.fullTs + kFullEarlyS) d.flags |= SD_FULL;
  add(d);
}

uint8_t SolarLearn::tick(const State &s, float lat, float lon, float capAh) {
  if (s.ts < 1700000000) return 0;
  const uint32_t now = s.ts;
  const uint16_t today = (uint16_t)((int64_t)(now + s.tzOff) / 86400);
  const float el = sunElevationDeg(now, lat, lon);
  const bool sunUp = el > -0.833f;
  uint8_t save = 0;

  // A day left open by a restart over dusk, or one from before midnight.
  if (td_.active && (td_.day != today || (el < kDuskDeg && now - td_.lastTs > kMaxGapS))) {
    finish(s);
    uint16_t nd = td_.nextDay, nf = td_.nextFc10;
    uint16_t was = td_.day;
    td_ = SolarToday();
    td_.day = was;  // done
    td_.nextDay = nd;
    td_.nextFc10 = nf;
    save |= SAVE_LOG | SAVE_TODAY;
  }

  if (!td_.active && sunUp && td_.day != today) {
    // Sunrise (or the hub came on during the day: a partial day).
    uint16_t nd = td_.nextDay, nf = td_.nextFc10;
    td_ = SolarToday();
    td_.active = true;
    td_.day = today;
    td_.startTs = now;
    td_.soc0 = socByte(s);
    if (el > kLateStartDeg) td_.flags |= SD_PARTIAL;
    // Prefer the forecast taken last evening (what tonight's mark was based on).
    td_.fc10 = nd == today && nf ? nf : forecastFor(s, today);
    save |= SAVE_TODAY;
    lastSave_ = now;
  }

  if (td_.active) {
    uint32_t dt = td_.lastTs && now > td_.lastTs && now - td_.lastTs <= kMaxGapS ? now - td_.lastTs : 0;
    if (!td_.fc10) td_.fc10 = forecastFor(s, today);
    if (td_.soc0 == 255) td_.soc0 = socByte(s);
    if (dt) {
      const Battery &b = s.bat;
      if (b.online) {
        td_.coveredS += dt;
        if (b.loadA > 0 && b.v > 0) td_.loadWh += b.loadA * b.v * dt / 3600.0f;
        if (b.soc >= 99 && !td_.fullTs) td_.fullTs = now;
      }
      if (b.acOn) td_.mainsS += dt;
      for (int i = 0; i < NUM_SOLAR; i++) {
        const Solar &p = s.solar[i];
        if (!p.online || p.batA <= 0) continue;
        float v = p.batV > 0 ? p.batV : b.v > 0 ? b.v : 13.2f;
        td_.slotWh[i] += p.batA * v * dt / 3600.0f;
      }
    }
    // A controller's own day total survives a hub restart. It's only trusted
    // once the controller has charged today (before that it can still show
    // yesterday's total until its own day starts).
    for (int i = 0; i < NUM_SOLAR; i++) {
      const Solar &p = s.solar[i];
      if (p.online && !p.viaBmpro && td_.slotWh[i] > 1 && p.yieldTodayKwh * 1000 > td_.ytWh[i])
        td_.ytWh[i] = p.yieldTodayKwh * 1000;
    }
    td_.lastTs = now;

    if (el < kDuskDeg) {
      finish(s);
      uint16_t was = td_.day;
      td_ = SolarToday();
      td_.day = was;  // done for today
      td_.nextDay = (uint16_t)(today + 1);
      td_.nextFc10 = forecastFor(s, td_.nextDay);
      save |= SAVE_LOG | SAVE_TODAY;
      lastSave_ = now;
    } else if (now - lastSave_ >= kSaveEveryS) {
      save |= SAVE_TODAY;
      lastSave_ = now;
    }
  } else if (!sunUp && td_.nextDay != today + 1 && td_.day == today) {
    // After dusk with no day-ahead forecast yet (it arrived late): keep trying.
    td_.nextDay = (uint16_t)(today + 1);
    td_.nextFc10 = forecastFor(s, td_.nextDay);
  } else if (!sunUp && td_.nextDay == today + 1 && !td_.nextFc10) {
    td_.nextFc10 = forecastFor(s, td_.nextDay);
  }

  updateOutlook(s, !sunUp, capAh);
  return save;
}

void SolarLearn::updateOutlook(const State &s, bool night, float capAh) {
  SolarOutlook o;
  const uint16_t today = (uint16_t)((int64_t)(s.ts + s.tzOff) / 86400);
  int hour = (int)(((int64_t)(s.ts + s.tzOff) % 86400) / 3600);
  o.forToday = night && hour < 12;  // after midnight, before sunrise: the next sun is today's
  uint16_t fc10 = forecastFor(s, o.forToday ? today : (uint16_t)(today + 1));
  if (fc10) {
    o.valid = true;
    o.fcMJ = fc10 / 10.0f;
    o.ratio = ratio(&o.days);
    o.guess = o.days < SF_MIN_DAYS;
    o.loadWh = clampU16(loadWh());
    o.expectWh = clampU16(o.fcMJ * o.ratio * SF_TRUST);
    o.markPct = markPct(o.fcMJ, capAh);
    if (td_.active) {
      float h = 0;
      for (int i = 0; i < NUM_SOLAR; i++) h += td_.slotWh[i] > td_.ytWh[i] ? td_.slotWh[i] : td_.ytWh[i];
      o.todayWh = clampU16(h);
    }
  }
  out_ = o;
}

void solarLogToJson(const SolarLearn &l, JsonObject o) {
  o["t"] = "sf_log";
  JsonArray a = o["d"].to<JsonArray>();
  for (int i = 0; i < l.count(); i++) {
    const SolarDay &d = l.day(i);
    JsonArray r = a.add<JsonArray>();
    r.add(d.day);
    r.add(d.fc10);
    r.add(d.harvWh);
    r.add(d.loadWh);
    r.add(d.soc0);
    r.add(d.soc1);
    r.add(d.flags);
  }
}

}  // namespace cv
