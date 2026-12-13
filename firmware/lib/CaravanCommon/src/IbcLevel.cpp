#include "IbcLevel.h"

namespace cv {

void ibcEncode(const IbcAdvert &a, uint8_t o[IBC_MFG_LEN]) {
  o[0] = IBC_COMPANY & 0xFF;
  o[1] = IBC_COMPANY >> 8;
  o[2] = 'I';
  o[3] = 'B';
  o[4] = 'C';
  o[5] = IBC_VERSION;
  o[6] = a.seq;
  o[7] = a.distMm & 0xFF;
  o[8] = a.distMm >> 8;
  o[9] = a.flags;
  o[10] = a.everyS;
  o[11] = 0;  // spare
}

bool ibcDecode(const uint8_t *m, size_t len, IbcAdvert &out) {
  if (!m || len < 11) return false;
  if (m[0] != (IBC_COMPANY & 0xFF) || m[1] != (IBC_COMPANY >> 8)) return false;
  if (m[2] != 'I' || m[3] != 'B' || m[4] != 'C' || m[5] != IBC_VERSION) return false;
  out.seq = m[6];
  out.distMm = (uint16_t)(m[7] | (m[8] << 8));
  out.flags = m[9];
  out.everyS = m[10] ? m[10] : 10;
  return true;
}

bool ibcCalValid(const IbcCal &c) {
  return c.fullMm >= IBC_MIN_MM && c.emptyMm <= IBC_MAX_MM && c.emptyMm >= c.fullMm + 100 && c.litres >= 50 &&
         c.litres <= 20000;
}

float ibcPercent(const IbcCal &c, uint16_t distMm) {
  if (c.emptyMm <= c.fullMm) return 0;
  float p = 100.0f * (float)((int)c.emptyMm - (int)distMm) / (float)(c.emptyMm - c.fullMm);
  return p < 0 ? 0 : p > 100 ? 100 : p;
}

}  // namespace cv
