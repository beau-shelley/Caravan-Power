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
- **Never stale.** No echo (probe fault, or water inside the blind zone) shows
  "no reading" instead of a number.

![wiring](img/ibc-sensor-wiring.png)

## Wiring

| AJ-SR04M | ESP32 DevKit |
|---|---|
| 5V | 5V / VIN (USB 5 V) |
| Trig / RX | GPIO 26 |
| Echo / TX | 1 kΩ to GPIO 27, plus 2 kΩ from GPIO 27 to GND (Echo is 5 V) |
| GND | GND |

Power: 12 V through a 1 A inline fuse into a sealed 12 V to 5 V USB buck,
USB cable into the DevKit. About 50 mA at 12 V. Leave the sensor's mode
resistor pads alone (factory trigger/echo mode).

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
from the walls and the filler neck. It can't see closer than about 25 cm, so
mount it at least 25 cm above the highest water level (a short riser on the
lid), or accept that the top part reads "Full".

On the phone: Admin > IBC tank. Empty = sensor face to the bottom, Full =
sensor face to the water when full (cm), Size = litres (1000 for a standard
IBC). "Empty now" / "Full now" copy the live reading into the boxes.

Hub command: `{"c":"ibc_set","e":1250,"f":300,"l":1000}` (mm, mm, litres).
State: `"ibc":{"d":610,"p":64,"l":640}` (absent when out of range;
`"ne":1` and no p/l when there is no echo). Meta: `"ibc":{"e":..,"f":..,"l":..}`.
