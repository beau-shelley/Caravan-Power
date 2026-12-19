# IBC water tank sensor (on the block)

An AJ-SR04M waterproof ultrasonic sensor on the IBC, read by a spare classic
ESP32 DevKit (`firmware/ibc-sensor`). The ESP32 broadcasts the distance to the
water in a Bluetooth advert every second (new reading every 10 s). The hub
listens, works out % and litres from the calibration set on the phone, and
the app, web page show an **IBC** gauge in the Water card.

- **Only while in range.** The IBC is in the state only while its adverts are
  heard (gone after 3 missed readings, at least 90 s). When the van is away
  from the block the gauge simply disappears. No offline alert.
- **No pairing.** Broadcast only (non-connectable), manufacturer data company
  id 0xFFFF with an `IBC` tag; format in `firmware/lib/CaravanCommon/src/IbcLevel.h`.
- **Never stale.** No echo (probe fault, or nothing in range) shows
  "no reading" instead of a number.

## Wiring

Two versions. Same firmware for both; only the sensor's supply and the Echo
wire differ.

### Small tank (IBC): 3.3 V, no resistors

![small tank wiring](img/tank-sensor-small-3v3.png)

| AJ-SR04M | ESP32 DevKit |
|---|---|
| 5V (VCC) | 3V3 |
| Trig / RX | GPIO 26 |
| Echo / TX | GPIO 27 (direct: Echo is 3.3 V when the sensor runs on 3.3 V) |
| GND | GND |

The AJ-SR04M is rated 3.0 to 5.5 V, but its range is shorter at 3.3 V. Fine
for an IBC (~1.2 m); if it shows "no reading", switch to the 5 V wiring.

### Large tank (Cowra): 5 V with a divider

![large tank wiring](img/tank-sensor-large-5v.png)

| AJ-SR04M | ESP32 DevKit |
|---|---|
| 5V | 5V / VIN (USB 5 V) |
| Trig / RX | GPIO 26 |
| Echo / TX | 1 kΩ to GPIO 27, plus 2 kΩ from GPIO 27 to GND (Echo is 5 V) |
| GND | GND |

Full range (up to ~4.5 m). Probe through the tank roof or hatch, at least
30 cm from the wall; the probe cable is 2.5 m, so the ESP32 box sits at the
tank top.

### Power (both)

12 V through a 1 A inline fuse into a sealed 12 V to 5 V USB buck, USB cable
into the DevKit. About 50 mA at 12 V. Leave the sensor's mode resistor pads
alone (factory trigger/echo mode).

ESP32-C3 SuperMini instead: env `ibc-c3`, Trig GPIO 3, Echo GPIO 4.

## Flash

```
cd firmware/ibc-sensor
pio run -e ibc-esp32 -t upload
pio device monitor        # "[ibc] #12 distance 812 mm" every 10 s
```

The on-board LED blinks briefly per reading, long blink = no echo.

## Mounting and calibration

The probe points straight down at the water from the top of the IBC, away
from the walls and the filler neck. The datasheet claims a ~20-25 cm blind
zone, but Beau's sensor reads right up to its face on the bench (2026-12-18),
so it can sit on the lid with no riser. Readings closer than 3 cm are treated
as noise, and Full can be set as close as 5 cm.

On the phone: Admin > IBC tank. Empty = sensor face to the bottom, Full =
sensor face to the water when full (cm), Size = litres (1000 for a standard
IBC). "Empty now" / "Full now" copy the live reading into the boxes.

Hub command: `{"c":"ibc_set","e":1250,"f":300,"l":1000}` (mm, mm, litres).
State: `"ibc":{"d":610,"p":64,"l":640}` (absent when out of range;
`"ne":1` and no p/l when there is no echo). Meta: `"ibc":{"e":..,"f":..,"l":..}`.
