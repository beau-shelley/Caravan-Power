from PIL import Image, ImageDraw, ImageFont
W,H=1400,900
im=Image.new("RGB",(W,H),"white"); d=ImageDraw.Draw(im)
F=lambda s: ImageFont.truetype("DejaVuSans.ttf",s); B=lambda s: ImageFont.truetype("DejaVuSans-Bold.ttf",s)
d.text((W/2,36),"Trailer level dongle - wiring (6 short wires, no header pins)",fill=(20,20,20),font=B(30),anchor="mm")
def board(x,y,w,h,col,title,pins,side):
    d.rounded_rectangle((x,y,x+w,y+h),14,fill=col,outline=(40,40,40),width=3)
    d.text((x+w/2,y+28),title,fill="white",font=B(24),anchor="mm")
    pos={}
    for i,(name) in enumerate(pins):
        py=y+80+i*52
        px=x+w if side=="r" else x
        d.ellipse((px-9,py-9,px+9,py+9),fill=(230,190,60),outline=(60,60,60),width=2)
        d.text((px-18 if side=="r" else px+18,py),name,fill="white",font=F(22),anchor="rm" if side=="r" else "lm")
        pos[name]=(px,py)
    return pos
usb=board(60,110,300,250,(120,120,125),"USB-A plug",["1  VBUS +5V","4  GND","2  D-  (not used)","3  D+  (not used)"],"r")
gy=board(60,420,300,360,(40,100,175),"GY-521 MPU-6050",["VCC","GND","SCL","SDA","AD0 (leave)","INT (leave)"],"r")
c3=board(1000,160,340,420,(110,70,190),"ESP32-C3 SuperMini",["5V","G","GPIO5","GPIO6","3V3 (not used)","GPIO8 = blue LED"],"l")
def wire(a,b,col,mx):
    (x1,y1),(x2,y2)=a,b
    d.line([(x1,y1),(mx,y1),(mx,y2),(x2,y2)],fill=col,width=6,joint="curve")
wire(usb["1  VBUS +5V"],(c3["5V"][0],c3["5V"][1]-6),(210,40,40),560)
wire(gy["VCC"],(c3["5V"][0],c3["5V"][1]+6),(230,110,110),860)
wire(usb["4  GND"],(c3["G"][0],c3["G"][1]-6),(30,30,30),620)
wire(gy["GND"],(c3["G"][0],c3["G"][1]+6),(90,90,90),800)
wire(gy["SDA"],c3["GPIO5"],(30,150,60),740)
wire(gy["SCL"],c3["GPIO6"],(230,170,20),680)
y=810
for t in ["Red: 5 V from the trailer USB port to the SuperMini 5V pin and the GY-521 VCC (it has its own 3.3 V regulator).",
          "Black/grey: grounds.   Green: SDA -> GPIO5.   Yellow: SCL -> GPIO6.",
          "Never plug the SuperMini's USB-C into a PC while the dongle is in a USB port (two 5 V supplies back-to-back)."]:
    d.text((60,y-20),t,fill=(30,30,30),font=F(19)); y+=30
im.save(__import__("os").path.join(__import__("os").path.dirname(__file__), "renders", "0-wiring.png"))
