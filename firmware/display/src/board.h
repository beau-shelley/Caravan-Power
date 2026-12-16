// Waveshare ESP32-S3-Touch-LCD-7B: RGB panel, GT911 touch and CH32 IO extension.
#pragma once
#include <Arduino.h>

// Panel resolution. The UI lays itself out from these two numbers (see
// ui/ui.h); the PC simulator can also render other sizes, e.g.
// -D DISPLAY_HOR_RES=800 -D DISPLAY_VER_RES=480.
#ifndef DISPLAY_HOR_RES
#define DISPLAY_HOR_RES 1024
#endif
#ifndef DISPLAY_VER_RES
#define DISPLAY_VER_RES 600
#endif

namespace board {
constexpr int SCREEN_W = DISPLAY_HOR_RES, SCREEN_H = DISPLAY_VER_RES;

void begin();          // panel + touch + LVGL
// Screen dimming. backlight(false) dims the panel to the dimmed level (it
// stays faintly lit); backlight(true) restores the awake level. While dimmed, a
// touch only wakes the screen: that whole touch, until the finger lifts, is
// kept from LVGL so nothing underneath gets pressed.
void backlight(bool on);
bool backlightOn();    // true = awake
// Brightness % used while awake and while dimmed (5-100). Day: 100/100;
// night: e.g. 40/10 (set from the phone).
void setBrightness(uint8_t awakePct, uint8_t dimPct);
uint32_t lastTouchMs();
}  // namespace board

// On-board RS485 (auto-direction transceiver)
#define PIN_RS485_TX 16
#define PIN_RS485_RX 15
