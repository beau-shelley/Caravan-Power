#!/usr/bin/env python3
"""Trailer level dongle enclosure: base (tub) + lid, with a USB-A plug moulded in.

Inside, front to back: USB-A male plug (solder type, e.g. Adafruit 1827 /
Core Electronics "USB DIY Slim Connector Shell A-M", plug only), then the
ESP32-C3 SuperMini stacked on top of the MPU-6050 (GY-521). The SuperMini's
own USB-C faces out the back, so it can be re-flashed without opening the case.

Coordinates: x = along the plug (x<0 sticks into the USB port), y = across,
z = up, z=0 = bottom of the base. MEASURE your parts and adjust P if needed.

    pip install manifold3d trimesh numpy matplotlib
    python enclosure.py OUTDIR
"""
import os, sys
import numpy as np
from manifold3d import Manifold
import trimesh

P = dict(
    wall=1.6, floor=1.4, lid_t=1.4,
    fit=0.3,               # total clearance around each board
    # USB-A plug (metal shell 12.0 x 4.5; 21 mm long incl. solder tabs, 12 mm goes into the port)
    plug_w=12.0, plug_h=4.5, plug_out=12.0, plug_in=7.5, plug_tol=0.2,
    tail_gap=2.5,          # room behind the plug for the solder tabs + wires
    # ESP32-C3 SuperMini 22.52 x 18.0, PCB ~1.0, USB-C ~3.3 tall on top
    c3_l=22.6, c3_w=18.0, c3_pcb=1.0, c3_top=3.4,
    usbc_w=9.4, usbc_h=3.6,
    # GY-521 (MPU-6050) 21.2 x 16.4, PCB 1.6, parts ~2 mm, no header pins
    gy_l=21.2, gy_w=16.4, gy_pcb=1.6, gy_top=2.2,
    stack_gap=0.8,         # foam tape / clearance between the two boards
    window_t=0.6,          # thin lid spot over the C3's LEDs (glows through in light PLA/PETG)
    snap=0.25,             # snap ridge on the lid lip
)


def box2(x0, x1, y0, y1, z0, z1):
    return Manifold.cube([x1 - x0, y1 - y0, z1 - z0]).translate([x0, y0, z0])


def dims(p):
    iw = p["c3_w"] + p["fit"]
    il = p["plug_in"] + p["tail_gap"] + p["c3_l"] + p["fit"]
    gy_z1 = p["floor"] + p["gy_pcb"] + p["gy_top"]
    c3_z0 = gy_z1 + p["stack_gap"]
    ih = gy_z1 + p["stack_gap"] + p["c3_pcb"] + p["c3_top"] + 0.2 - p["floor"]
    return iw, il, ih, c3_z0


def outer(p):
    iw, il, ih, _ = dims(p)
    w = p["wall"]
    return (0.0, il + 2 * w, -(iw / 2 + w), iw / 2 + w, 0.0, p["floor"] + ih + p["lid_t"])


def rounded(x0, x1, y0, y1, z0, z1, r):
    """Box with vertical edges rounded (r) - nicer to hold."""
    pts = []
    for cx, cy, a0 in ((x1 - r, y1 - r, 0), (x0 + r, y1 - r, 90), (x0 + r, y0 + r, 180), (x1 - r, y0 + r, 270)):
        for a in np.linspace(a0, a0 + 90, 8):
            pts.append((cx + r * np.cos(np.radians(a)), cy + r * np.sin(np.radians(a))))
    from manifold3d import CrossSection
    return Manifold.extrude(CrossSection([pts]), z1 - z0).translate([0, 0, z0])


def base(p):
    iw, il, ih, c3_z0 = dims(p)
    w, f = p["wall"], p["floor"]
    X0, X1, Y0, Y1, Z0, Z1 = outer(p)
    zt = f + ih  # top of the base walls
    b = rounded(X0, X1, Y0, Y1, 0, zt, 2.5) - box2(w, X1 - w, -iw / 2, iw / 2, f, zt + 1)
    # plug: centre height, U-slot through the front wall so it drops in from the top
    pz0 = zt / 2 + p["lid_t"] / 2 - p["plug_h"] / 2
    pw, ph = p["plug_w"] + p["plug_tol"], p["plug_h"] + p["plug_tol"]
    # cradle block under/around the plug, then the slot
    cr = box2(w, w + p["plug_in"], -pw / 2 - 1.2, pw / 2 + 1.2, f, pz0)
    b = b + cr
    b = b - box2(-1, w + p["plug_in"], -pw / 2, pw / 2, pz0, zt + 1)
    # back stop for the plug (rib with a window for the solder tabs)
    xs = w + p["plug_in"]
    stop = box2(xs, xs + 1.0, -pw / 2 - 1.2, pw / 2 + 1.2, f, pz0 + ph) - box2(xs - 1, xs + 2, -4.5, 4.5, pz0 + 0.8, pz0 + ph + 1)
    b = b + stop
    # GY-521 locating pocket in the floor (0.6 deep) at the rear
    gx1 = X1 - w - p["fit"] / 2
    gx0 = gx1 - (p["gy_l"] + p["fit"])
    b = b - box2(gx0, gx1, -(p["gy_w"] + p["fit"]) / 2, (p["gy_w"] + p["fit"]) / 2, f - 0.6, f + 0.01)
    # ledges the C3 rests on (along both long walls, clear of the GY-521's parts)
    lx0 = X1 - w - p["c3_l"] - p["fit"]
    for s in (-1, 1):
        y_out = s * iw / 2
        y_in = s * (iw / 2 - 0.7)   # narrow beside the GY-521 board edge...
        b = b + box2(lx0, X1 - w, min(y_out, y_in), max(y_out, y_in), f, c3_z0)
        y_in = s * (iw / 2 - 1.3)   # ...wider above it (0.6 mm overhang prints fine)
        b = b + box2(lx0, X1 - w, min(y_out, y_in), max(y_out, y_in), f + 1.3, c3_z0)
    # rear opening for the C3's USB-C (flash without opening)
    uz0 = c3_z0 + p["c3_pcb"] - 0.2
    b = b - box2(X1 - w - 1, X1 + 1, -p["usbc_w"] / 2, p["usbc_w"] / 2, uz0, uz0 + p["usbc_h"])
    # snap groove inside the walls, 0.8 below the top
    gz = zt - 1.2
    b = b - box2(w - p["snap"], X1 - w + p["snap"], -iw / 2 - p["snap"], iw / 2 + p["snap"], gz, gz + 0.6)
    return b


def lid(p):
    """Printed upside down (flat top on the bed). Modelled in place."""
    iw, il, ih, c3_z0 = dims(p)
    w, f = p["wall"], p["floor"]
    X0, X1, Y0, Y1, Z0, Z1 = outer(p)
    zt = f + ih
    c = 0.15
    top = rounded(X0, X1, Y0, Y1, zt, Z1, 2.5)
    lip = box2(w + c, X1 - w - c, -iw / 2 + c, iw / 2 - c, zt - 2.0, zt) - box2(w + c + 1.0, X1 - w - c - 1.0, -iw / 2 + c + 1.0, iw / 2 - c - 1.0, zt - 3, zt + 0.1)
    # snap ridge on the lip's outside
    gz = zt - 1.2
    ridge = box2(w + c - p["snap"], X1 - w - c + p["snap"], -iw / 2 + c - p["snap"], iw / 2 - c + p["snap"], gz + 0.1, gz + 0.5) - box2(w + c + 0.5, X1 - w - c - 0.5, -iw / 2 + c + 0.5, iw / 2 - c - 0.5, gz, gz + 1)
    l = top + lip + ridge
    # clamp tongue: fills the U-slot above the plug and holds it down
    pz0 = zt / 2 + p["lid_t"] / 2 - p["plug_h"] / 2
    pw, ph = p["plug_w"] + p["plug_tol"], p["plug_h"] + p["plug_tol"]
    l = l + box2(0, w + p["plug_in"] - 0.2, -pw / 2 + 0.1, pw / 2 - 0.1, pz0 + ph, zt)
    # pressers that hold the C3 down on its ledges
    pc = c3_z0 + p["c3_pcb"] + 0.05
    for s in (-1, 1):
        y = s * (iw / 2 - 1.3)
        l = l + box2(X1 - w - p["c3_l"] + 2, X1 - w - 5, y - 0.6, y + 0.6, pc, zt)
    # rear opening for USB-C continues into the lid side if needed
    uz0 = c3_z0 + p["c3_pcb"] - 0.2
    l = l - box2(X1 - w - 3, X1 + 1, -p["usbc_w"] / 2, p["usbc_w"] / 2, uz0, uz0 + p["usbc_h"])
    # thin window over the board so the LEDs show
    l = l - box2(X1 - w - p["c3_l"] + 3, X1 - w - 6, -4.5, 4.5, zt - 0.1, Z1 - p["window_t"])
    return l


def plug_model(p):
    iw, il, ih, c3_z0 = dims(p)
    zt = p["floor"] + ih
    pz0 = zt / 2 + p["lid_t"] / 2 - p["plug_h"] / 2
    return box2(-p["plug_out"], p["wall"] + p["plug_in"], -p["plug_w"] / 2, p["plug_w"] / 2, pz0, pz0 + p["plug_h"])


def boards(p):
    iw, il, ih, c3_z0 = dims(p)
    w, f = p["wall"], p["floor"]
    X0, X1, *_ = outer(p)
    gx1 = X1 - w - p["fit"] / 2
    gy = box2(gx1 - p["gy_l"], gx1, -p["gy_w"] / 2, p["gy_w"] / 2, f - 0.6, f - 0.6 + p["gy_pcb"])
    gy = gy + box2(gx1 - 14, gx1 - 10, -2, 2, f - 0.6 + p["gy_pcb"], f - 0.6 + p["gy_pcb"] + 0.9)  # MPU chip
    cx1 = X1 - w - 0.1
    c3 = box2(cx1 - p["c3_l"], cx1, -p["c3_w"] / 2, p["c3_w"] / 2, c3_z0, c3_z0 + p["c3_pcb"])
    c3 = c3 + box2(cx1 - 7.3, cx1 + 0.6, -4.5, 4.5, c3_z0 + p["c3_pcb"], c3_z0 + p["c3_pcb"] + 3.2)  # USB-C
    c3 = c3 + box2(cx1 - 16, cx1 - 10, -3, 3, c3_z0 + p["c3_pcb"], c3_z0 + p["c3_pcb"] + 0.9)  # chip
    return gy, c3


def to_trimesh(m):
    mesh = m.to_mesh()
    return trimesh.Trimesh(vertices=np.array(mesh.vert_properties)[:, :3], faces=np.array(mesh.tri_verts))


def main(out):
    os.makedirs(out, exist_ok=True)
    p = P
    b, l = base(p), lid(p)
    X0, X1, Y0, Y1, Z0, Z1 = outer(p)
    tb = to_trimesh(b)
    tl = to_trimesh(l)
    tb.export(os.path.join(out, "trailer-level-base.stl"))
    # lid flipped for printing: flat top on the bed
    tlp = tl.copy()
    tlp.apply_transform(trimesh.transformations.rotation_matrix(np.pi, [1, 0, 0]))
    tlp.apply_translation([0, 0, -tlp.bounds[0][2]])
    tlp.export(os.path.join(out, "trailer-level-lid.stl"))
    for n, t in (("base", tb), ("lid", tlp)):
        print(n, "watertight" if t.is_watertight else "NOT watertight", "size", np.round(t.extents, 1))
    print("body %.1f x %.1f x %.1f mm, plug sticks out %.1f mm" % (X1 - X0, Y1 - Y0, Z1 - Z0, p["plug_out"]))
    gy, c3 = boards(p)
    for n, m in (("_plug", plug_model(p)), ("_gy521", gy), ("_c3", c3)):
        to_trimesh(m).export(os.path.join(out, n + ".stl"))


if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else ".")
