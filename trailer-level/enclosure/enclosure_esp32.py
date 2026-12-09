#!/usr/bin/env python3
"""Larger box for the classic ESP32 DevKit (30 pin, WROOM-32) + GY-521, fed by
a short USB cable. Better Bluetooth range than the SuperMini dongle.

Both boards keep their header pins and are joined with 4 female-female jumper
("dupont") wires, so no soldering. The DevKit sits upside down (pins up) on
four pegs through its mounting holes; the GY-521 sits in a floor pocket next to
it (stick it down with foam tape: it must not move). The USB socket lines up
with a hole in the end wall. Two screw tabs fix the box to the trailer.

Coordinates: x along the DevKit (USB end at x=0), y across, z up.
MEASURE your DevKit (length, width, hole spacing) and adjust P.

    python enclosure_esp32.py OUTDIR
"""
import os, sys
from enclosure import box2, rounded, to_trimesh
from manifold3d import Manifold
import numpy as np

P = dict(
    wall=2.0, floor=2.0, lid_t=2.0,
    # DevKit V1 30-pin. Holes measured on Beau's board: 44.6 x 23.7 apart.
    kit_l=55.5, kit_w=28.5, kit_pcb=1.6, kit_under=4.0,   # parts on the (now downward) component side
    hole_dx=44.6, hole_dy=23.7, hole_d=3.0,
    peg_h=6.0,              # post height: clears the module, USB socket and buttons
    usb_w=13.0, usb_h=9.0,  # hole for the cable plug (USB-C or micro-USB overmould)
    usb_z=None,             # auto: centred on the socket
    # GY-521 21.2 x 16.4, header pins up
    gy_l=21.2, gy_w=16.4,
    gap=5.0,                # between the two boards (jumper wires)
    head_room=24.0,         # above the DevKit PCB: pins 8.5 + dupont housings + wire bends
    tab_l=10.0, tab_hole=4.5,
    snap=0.25,
)


def dims(p):
    iw = 1.0 + p["kit_w"] + p["gap"] + p["gy_w"] + 1.5
    il = 1.0 + p["kit_l"] + 1.0
    pcb_z = p["floor"] + p["peg_h"]
    ih = p["peg_h"] + p["kit_pcb"] + p["head_room"]
    return iw, il, ih, pcb_z


def outer(p):
    iw, il, ih, _ = dims(p)
    w = p["wall"]
    return 0.0, il + 2 * w, 0.0, iw + 2 * w, 0.0, p["floor"] + ih + p["lid_t"]


def kit_xy(p):
    w = p["wall"]
    return w + 1.0, w + 1.0  # board's corner (x0, y0)


def base(p):
    iw, il, ih, pcb_z = dims(p)
    w, f = p["wall"], p["floor"]
    X0, X1, Y0, Y1, Z0, Z1 = outer(p)
    zt = f + ih
    b = rounded(X0, X1, Y0, Y1, 0, zt, 3) - box2(w, X1 - w, w, Y1 - w, f, zt + 1)
    # screw tabs on both long sides (clear of the USB end)
    for y0 in (-p["tab_l"], Y1):
        t = box2(X1 / 2 - 8, X1 / 2 + 8, y0, y0 + p["tab_l"], 0, 3)
        cy_ = y0 + p["tab_l"] / 2
        hole = Manifold.cylinder(10, p["tab_hole"] / 2, p["tab_hole"] / 2, 32).translate([X1 / 2, cy_, -1])
        b = b + (t - hole)
    # pegs through the DevKit's holes
    kx, ky = kit_xy(p)
    cx, cy = kx + p["kit_l"] / 2, ky + p["kit_w"] / 2
    for sx in (-1, 1):
        for sy in (-1, 1):
            px, py = cx + sx * p["hole_dx"] / 2, cy + sy * p["hole_dy"] / 2
            b = b + Manifold.cylinder(p["peg_h"], 3.0, 3.0, 32).translate([px, py, f])
            b = b + Manifold.cylinder(3.0, p["hole_d"] / 2 - 0.25, p["hole_d"] / 2 - 0.35, 24).translate([px, py, f + p["peg_h"]])
    # USB cable hole in the end wall (socket is on the downward side of the board)
    uz = p["usb_z"] if p["usb_z"] is not None else pcb_z - 1.6
    b = b - box2(-1, w + 1, cy - p["usb_w"] / 2, cy + p["usb_w"] / 2, uz - p["usb_h"] / 2, uz + p["usb_h"] / 2)
    # GY-521 pocket (0.8 deep) at the far end, beside the DevKit
    gy0 = ky + p["kit_w"] + p["gap"]
    gx1 = X1 - w - 1.0
    b = b - box2(gx1 - p["gy_l"] - 0.3, gx1, gy0, gy0 + p["gy_w"] + 0.3, f - 0.8, f + 0.01)
    # snap groove
    gz = zt - 1.4
    b = b - box2(w - p["snap"], X1 - w + p["snap"], w - p["snap"], Y1 - w + p["snap"], gz, gz + 0.6)
    return b


def lid(p):
    iw, il, ih, pcb_z = dims(p)
    w, f = p["wall"], p["floor"]
    X0, X1, Y0, Y1, Z0, Z1 = outer(p)
    zt = f + ih
    c = 0.15
    l = rounded(X0, X1, Y0, Y1, zt, Z1, 3)
    l = l + (box2(w + c, X1 - w - c, w + c, Y1 - w - c, zt - 2.5, zt)
             - box2(w + c + 1.2, X1 - w - c - 1.2, w + c + 1.2, Y1 - w - c - 1.2, zt - 3, zt + 0.1))
    gz = zt - 1.4
    l = l + (box2(w + c - p["snap"], X1 - w - c + p["snap"], w + c - p["snap"], Y1 - w - c + p["snap"], gz + 0.1, gz + 0.5)
             - box2(w + c + 0.5, X1 - w - c - 0.5, w + c + 0.5, Y1 - w - c - 0.5, gz, gz + 1))
    # two posts that press the DevKit down onto its pegs (on the PCB edge, clear of the pin rows)
    kx, ky = kit_xy(p)
    cy = ky + p["kit_w"] / 2
    for x in (kx + 2.0, kx + p["kit_l"] - 6.0):
        l = l + box2(x, x + 4.0, cy - 2.0, cy + 2.0, pcb_z + p["kit_pcb"] + 0.1, zt)
    return l


def parts(p):
    iw, il, ih, pcb_z = dims(p)
    kx, ky = kit_xy(p)
    w, f = p["wall"], p["floor"]
    X0, X1, *_ = outer(p)
    kit = box2(kx, kx + p["kit_l"], ky, ky + p["kit_w"], pcb_z, pcb_z + p["kit_pcb"])
    kit = kit + box2(kx + p["kit_l"] - 25.5, kx + p["kit_l"] - 7.5, ky + 6, ky + p["kit_w"] - 6, pcb_z - 3.2, pcb_z)  # WROOM module
    cy = ky + p["kit_w"] / 2
    kit = kit + box2(kx - 0.5, kx + 7.5, cy - 4.5, cy + 4.5, pcb_z - 3.2, pcb_z)  # USB socket
    for sy in (ky + 1.3, ky + p["kit_w"] - 1.3 - 2.54):  # header rows, pins up
        kit = kit + box2(kx + 6, kx + 6 + 15 * 2.54, sy, sy + 2.54, pcb_z + p["kit_pcb"], pcb_z + p["kit_pcb"] + 8.5)
    gy0 = ky + p["kit_w"] + p["gap"]
    gx1 = X1 - w - 1.0
    gy = box2(gx1 - p["gy_l"], gx1, gy0 + 0.15, gy0 + 0.15 + p["gy_w"], f - 0.8, f + 0.8)
    gy = gy + box2(gx1 - 2.54 * 8 - 0.4, gx1 - 0.4, gy0 + 1, gy0 + 3.54, f + 0.8, f + 9.3)  # header pins up
    return kit, gy


def main(out):
    os.makedirs(out, exist_ok=True)
    p = P
    b, l = base(p), lid(p)
    tb, tl = to_trimesh(b), to_trimesh(l)
    import trimesh
    tb.export(os.path.join(out, "trailer-level-esp32-base.stl"))
    tlp = tl.copy()
    tlp.apply_transform(trimesh.transformations.rotation_matrix(np.pi, [1, 0, 0]))
    tlp.apply_translation([0, 0, -tlp.bounds[0][2]])
    tlp.export(os.path.join(out, "trailer-level-esp32-lid.stl"))
    X0, X1, Y0, Y1, Z0, Z1 = outer(p)
    for n, t in (("base", tb), ("lid", tlp)):
        print(n, "watertight" if t.is_watertight else "NOT watertight", np.round(t.extents, 1))
    print("box %.0f x %.0f x %.0f mm (+ %.0f mm screw tabs each side)" % (X1 - X0, Y1 - Y0, Z1 - Z0, p["tab_l"]))


if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else ".")
