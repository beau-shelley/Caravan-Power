import os
from PIL import Image, ImageDraw, ImageFont
W, H = 1400, 700
im = Image.new("RGB", (W, H), "white"); d = ImageDraw.Draw(im)
F = lambda s: ImageFont.truetype("DejaVuSans.ttf", s); B = lambda s: ImageFont.truetype("DejaVuSans-Bold.ttf", s)
d.text((W / 2, 36), "Classic ESP32 version - wiring (4 female-female jumper wires)", fill=(20, 20, 20), font=B(30), anchor="mm")
def board(x, y, w, h, col, title, pins, side):
    d.rounded_rectangle((x, y, x + w, y + h), 14, fill=col, outline=(40, 40, 40), width=3)
    d.text((x + w / 2, y + 28), title, fill="white", font=B(24), anchor="mm")
    pos = {}
    for i, n in enumerate(pins):
        py = y + 80 + i * 52
        px = x + w if side == "r" else x
        d.ellipse((px - 9, py - 9, px + 9, py + 9), fill=(230, 190, 60), outline=(60, 60, 60), width=2)
        d.text((px - 18 if side == "r" else px + 18, py), n, fill="white", font=F(22), anchor="rm" if side == "r" else "lm")
        pos[n] = (px, py)
    return pos
gy = board(60, 110, 320, 360, (40, 100, 175), "GY-521 MPU-6050", ["VCC", "GND", "SCL", "SDA", "AD0 (leave)", "INT (leave)"], "r")
kit = board(980, 110, 360, 360, (35, 35, 40), "ESP32 DevKit (30 pin)", ["3V3", "GND", "D22 (SCL)", "D21 (SDA)", "D2 = blue LED", "USB: short cable"], "l")
def wire(a, b, col, mx):
    (x1, y1), (x2, y2) = a, b
    d.line([(x1, y1), (mx, y1), (mx, y2), (x2, y2)], fill=col, width=6, joint="curve")
wire(gy["VCC"], kit["3V3"], (210, 40, 40), 600)
wire(gy["GND"], kit["GND"], (30, 30, 30), 660)
wire(gy["SCL"], kit["D22 (SCL)"], (230, 170, 20), 720)
wire(gy["SDA"], kit["D21 (SDA)"], (30, 150, 60), 780)
y = 540
for t in ["Red 3V3 -> VCC, black GND -> GND, yellow D22 -> SCL, green D21 -> SDA. No soldering if both boards have header pins.",
          "Power: a short USB cable from the trailer's USB port to the DevKit's own USB socket.",
          "Flash:  pio run -e trailer-level-esp32 -t upload   (same app, same calibration, same sensor naming)."]:
    d.text((60, y), t, fill=(30, 30, 30), font=F(19)); y += 34
im.save(os.path.join(os.path.dirname(os.path.abspath(__file__)), "renders", "esp32-0-wiring.png"))
