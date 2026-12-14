# Trailer level (separate project)

A tiny level sensor that plugs straight into a **USB-A port** on the trailer and
talks **Bluetooth** to its own small **Trailer Level** Android app (with an
**Android Auto** screen for parking), showing a bubble level and how many mm to
raise each wheel / the hitch. Stand-alone: no hub, no Wi-Fi, no caravan app,
no wiring in the trailer.

Nothing here is shared with the caravan firmware. The levelling maths in
`firmware/lib/Leveling` is a copy of the caravan's (same proven code), so a
change to one never affects the other.

| Folder | What |
|---|---|
| `firmware/` | ESP32-C3 SuperMini firmware (PlatformIO) |
| `test/` | Host test for the levelling maths (sensor mounted at random angles) |
| `enclosure/` | 3D-printed case: `stl/` to print, `renders/`, and the scripts that make them |
| `android/` | Trailer Level app: phone screen + Android Auto screen |
| `../web/trailer-level.html` | Backup phone page, no install (Chrome, Web Bluetooth) |

![assembled](enclosure/renders/1-assembled-plug-end.png)

## Parts (about $15)

| Part | Notes |
|---|---|
| ESP32-C3 SuperMini | 22.5 x 18 mm, USB-C. AliExpress / eBay ~$5 |
| GY-521 MPU-6050 | same sensor as the caravan hub, ~$5 |
| USB-A male solder plug | e.g. Adafruit 1827 "USB DIY Slim Connector Shell A-M" (Core Electronics, $2.05). Use the plug only, not its shell |
| Thin wire, thin double-sided foam tape | |

Size: body **36 x 22 x 12 mm** plus the 12 mm plug, about 10 g, like a chunky
USB stick. If the trailer's USB socket is tight against another one, check the
22 mm width fits.

## Wiring

![wiring](enclosure/renders/0-wiring.png)

| From | To |
|---|---|
| USB-A pin 1 (+5 V) | SuperMini **5V**, GY-521 **VCC** |
| USB-A pin 4 (GND) | SuperMini **G**, GY-521 **GND** |
| GY-521 **SDA** | SuperMini **GPIO5** |
| GY-521 **SCL** | SuperMini **GPIO6** |

Solder wires directly (no header pins) to keep it thin. USB data pins are not
used: the port only powers it.

**Never** plug the SuperMini's USB-C into a PC while the dongle is in a USB
port: that connects two 5 V supplies together.

## Flash

```
cd trailer-level/firmware
pio run -e trailer-level -t upload        # SuperMini: its own USB-C to the PC
pio device monitor       # optional: shows "[level] MPU-6050 found"
```
If the upload can't find the board, hold **BOOT**, tap **RESET**, release BOOT, retry.

Blue LED: short blink every 2 s = waiting for a phone, steady = phone
connected, fast flashing = sensor not answering (check SDA/SCL).

## Assemble

1. Print `enclosure/stl/trailer-level-base.stl` upright and
   `trailer-level-lid.stl` flat side down (PLA or PETG, 0.2 mm layers, no
   supports). A light colour lets the LED glow through the thin spot in the lid.
2. Solder the wires; flash and check it works on the bench.
3. Drop the USB-A plug into its slot (shell out through the front). A dab of
   epoxy or super glue in the cradle makes it rock solid.
4. Stick the GY-521 (parts up) into its pocket in the floor with foam tape:
   it must not be able to move.
5. Lay the SuperMini on the side ledges, USB-C to the rear opening.
6. Snap the lid on (a drop of glue if you never want to open it).

![exploded](enclosure/renders/3-exploded.png)

`enclosure/enclosure.py` makes the STLs (`pip install manifold3d trimesh numpy`);
all sizes are at the top in `P`. Measure your parts and change them if needed.

## Range (phone in the car, sensor at the back of the trailer)

- The dongle transmits at full power (+18 dBm).
- Once connected, the app switches the link to Bluetooth 5 **long range**
  (Coded PHY, about 4x the range) when the phone supports it (most Android
  phones from ~2019 on). If a phone drops the link soon after that switch, the
  app remembers and stays on the normal mode for that sensor.
- The app shows the live signal next to the sensor ("signal good (-72 dBm) ·
  long range"); the car screen warns when it's very weak. Check it with the
  phone where it sits while driving.
- Weakest part is the SuperMini's tiny chip antenna. If range is still poor,
  swap the board for a **Seeed XIAO ESP32-C3** (same size, same firmware and
  wiring: SDA D3/GPIO5, SCL D4/GPIO6) with its external antenna stuck on the
  outside of the case; it has no blue status LED.

## Classic ESP32 version (bigger box, better range)

If the SuperMini's range isn't enough, use a classic **ESP32 DevKit** (30 pin,
WROOM-32, e.g. the spare hub boards). Its PCB antenna reaches further. It is
Bluetooth 4.2, so the app just skips the long-range mode. Same app, same
calibration, same "Trailer Level XXXX" naming.

- Flash: `pio run -e trailer-level-esp32 -t upload`
- Wiring: 4 female-female jumper wires, no soldering (GY-521 VCC to 3V3, GND to
  GND, SCL to D22, SDA to D21). Blue LED (D2) works the same as on the dongle.
- Power: a short USB cable from the trailer's USB port to the DevKit.
- Box: `stl/trailer-level-esp32-base.stl` + `-lid.stl`, 62 x 56 x 36 mm with
  two screw tabs. The DevKit sits pins-up on four pegs through its holes
  (measured 44.6 x 23.7 apart), and the GY-521 sticks into the floor pocket
  beside it with foam tape. Screw the box down firmly: if it can move, the
  level reading moves with it. Sizes are in `enclosure_esp32.py`.

![esp32 box](enclosure/renders/esp32-2-inside.png)
![esp32 wiring](enclosure/renders/esp32-0-wiring.png)

## Phone app

Install **Trailer Level** on the phone: on the repo's GitHub **Releases** page
open the newest "Trailer Level app" and download the `.apk` (allow installs
from the browser when asked). Open it and allow Bluetooth.

- It finds level sensors nearby by itself: the one used last time if it's in
  range, otherwise the nearest. Several sensors (e.g. two trailers) are listed;
  tap one to use it, and **Rename** to call it "Camper trailer" etc. Each
  sensor also has its own name built in ("Trailer Level 3F2A").
- Set level / Learn front / trailer size / reset are all in the app.

### Android Auto

The same level shows on the car screen while parking: a bubble picture plus
"Left wheel: up 22 mm" / "Hitch: down 26 mm", and **Next sensor** if more than
one is in range. Bluetooth LE runs at the same time as Android Auto (wired or
wireless), so the phone stays linked to both. (Wi-Fi would not: wireless
Android Auto uses the phone's Wi-Fi to talk to the car.)

Android Auto hides apps that aren't from the Play Store until you allow them, once:
1. Phone Settings > Connected devices > Connection preferences > Android Auto
   (or the Android Auto app), tap **Version** about 10 times, accept.
2. **⋮ > Developer settings** > tick **Unknown sources**.
3. Reconnect to the car: **Trailer Level** is in the car's app launcher.

Many cars switch to the reversing camera in reverse and show Android Auto again
in drive/park, and Android Auto may cut detail while moving.

The page `web/trailer-level.html` (Chrome on Android, `?demo` for a preview)
does the same as the phone app without installing anything, as a backup.

### How it knows front from side to side

The sensor only feels which way gravity pulls, in its own tilted frame.
1. **Set level** (trailer level): that direction becomes "straight down".
2. **Learn front**: lifting the jockey wheel tips the trailer nose-up, and the
   only direction the reading moves is along the trailer, so the sensor now
   knows which way is front. Side to side is simply square to that.
Without step 2 it guesses that the board's long edge points forward.

### Calibrate once (it is stored in the dongle)

1. **Set level**: park the trailer on ground you've checked with a spirit level
   and press it. Any mounting angle is cancelled out.
2. **Learn front**: raise the front 2-3 cm with the jockey wheel and press it.
   Now the dongle knows which way the trailer faces.
3. Under *Trailer size* enter wheel centre-to-centre and
   axle-to-hitch distances for the mm advice.

The calibration and dimensions are saved in the ESP32's flash (NVS). Unplugging
does not lose them, and a power cut mid-save keeps the previous copy. They are
written only when you press one of those buttons. Redo 1 and 2 if you move the
dongle to a different USB port (or plug it in a different way round).

## Bluetooth protocol

Service `8d5c0101-6b0e-4e4f-9c6a-2f1c7a4e0001` (the caravan hub uses `8d5c0001-…`,
so the two pages never connect to the wrong device).

- `…0102` read/notify, 5 Hz, 9 bytes little-endian: int16 pitch x100 (+ front
  high), int16 roll x100 (+ left high), uint8 flags (1 sensor ok, 2 level set,
  4 front learned, 8 calibrating), uint16 track mm, uint16 axle-to-hitch mm.
- `…0103` write text: `zero`, `front`, `reset`, `dims:<track>,<hitch>`.
