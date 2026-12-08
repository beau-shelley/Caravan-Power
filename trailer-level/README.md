# Trailer level (separate project)

A tiny level sensor that plugs straight into a **USB-A port** on the trailer and
talks **Bluetooth** to a phone page showing a bubble level and how many mm to
raise each wheel / the hitch. No hub, no Wi-Fi, no wiring in the trailer.

Nothing here is shared with the caravan firmware. The levelling maths in
`firmware/lib/Leveling` is a copy of the caravan's (same proven code), so a
change to one never affects the other.

| Folder | What |
|---|---|
| `firmware/` | ESP32-C3 SuperMini firmware (PlatformIO) |
| `test/` | Host test for the levelling maths (sensor mounted at random angles) |
| `enclosure/` | 3D-printed case: `stl/` to print, `renders/`, and the scripts that make them |
| `../web/trailer-level.html` | Phone page (lives in `web/` so GitHub Pages hosts it with the caravan level page) |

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
pio run -t upload        # SuperMini's own USB-C to the PC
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

## Phone

Open **web/trailer-level.html** in **Chrome on Android** (iPhone: Bluefy
browser) from GitHub Pages, tap **Connect to trailer**, pick "Trailer Level".
Use Chrome's menu > *Add to Home screen* for an app-like icon; it works offline
after the first visit. `?demo` shows it without the dongle.

### Calibrate once (it is stored in the dongle)

1. **Set level**: park the trailer on ground you've checked with a spirit level
   and press it. Any mounting angle is cancelled out.
2. **Learn front**: raise the front 2-3 cm with the jockey wheel and press it.
   Now the dongle knows which way the trailer faces.
3. Open *Trailer dimensions* and enter wheel centre-to-centre and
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
