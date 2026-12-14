#!/usr/bin/env python3
"""Renders the classic-ESP32 box.  python render_esp32.py OUTDIR"""
import os, sys
import enclosure_esp32 as E
from render import render


def main(out):
    os.makedirs(out, exist_ok=True)
    p = E.P
    b, l = E.base(p), E.lid(p)
    kit, gy = E.parts(p)
    X0, X1, Y0, Y1, Z0, Z1 = E.outer(p)
    shell, lidc, blue, black = (95, 108, 120), (150, 162, 172), (40, 100, 175), (35, 35, 40)
    render([(b, shell), (l, lidc)], f"{out}/esp32-1-assembled.png", 28, -130,
           f"Classic ESP32 box: {X1-X0:.0f} x {Y1-Y0:.0f} x {Z1-Z0:.0f} mm + screw tabs")
    render([(b, shell), (kit, black), (gy, blue)], f"{out}/esp32-2-inside.png", 55, -120,
           "Lid off: DevKit pins-up on pegs, GY-521 beside it")
    render([(b, shell), (kit, black), (gy, blue), (l.translate([0, 0, 40]), lidc)], f"{out}/esp32-3-exploded.png", 50, -60,
           "Exploded: 4 jumper wires join the two boards")
    render([(b, shell), (l, lidc)], f"{out}/esp32-4-usb-end.png", 15, -165, "USB cable goes in this end")


if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else "renders")
