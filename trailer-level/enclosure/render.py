#!/usr/bin/env python3
"""Renders the enclosure with a small z-buffer renderer (numpy + Pillow only,
no GPU).  python render.py OUTDIR"""
import os, sys
import numpy as np
from PIL import Image, ImageDraw, ImageFont
import enclosure as E


def rot(elev, azim):
    a, e = np.radians(azim), np.radians(elev)
    # camera looks from direction (cos e cos a, cos e sin a, sin e) toward the origin
    f = -np.array([np.cos(e) * np.cos(a), np.cos(e) * np.sin(a), np.sin(e)])
    r = np.cross(f, [0, 0, 1]); r /= np.linalg.norm(r)
    u = np.cross(r, f)
    return np.stack([r, u, -f])  # rows: screen x, screen y, depth toward viewer


def render(parts, path, elev, azim, title, W=1200, H=900):
    R = rot(elev, azim)
    light = np.array([0.35, 0.5, 0.8]); light /= np.linalg.norm(light)  # in camera space
    meshes = []
    for m, color in parts:
        t = E.to_trimesh(m)
        v = t.vertices @ R.T
        meshes.append((v, t.faces, t.face_normals @ R.T, np.array(color, float)))
    allv = np.vstack([m[0] for m in meshes])
    lo, hi = allv.min(0), allv.max(0)
    s = min((W * 0.86) / (hi[0] - lo[0]), (H * 0.78) / (hi[1] - lo[1]))
    cx, cy = (lo[0] + hi[0]) / 2, (lo[1] + hi[1]) / 2
    zbuf = np.full((H, W), -np.inf)
    img = np.ones((H, W, 3)) * 255
    nbuf = np.zeros((H, W), int) - 1
    fid = 0
    for v, faces, normals, color in meshes:
        px = (v[:, 0] - cx) * s + W / 2
        py = H / 2 + 30 - (v[:, 1] - cy) * s
        for f, n in zip(faces, normals):
            fid += 1
            if n[2] <= 0:  # back face
                continue
            x, y, z = px[f], py[f], v[f, 2]
            x0, x1 = int(max(np.floor(x.min()), 0)), int(min(np.ceil(x.max()), W - 1))
            y0, y1 = int(max(np.floor(y.min()), 0)), int(min(np.ceil(y.max()), H - 1))
            if x1 < x0 or y1 < y0:
                continue
            gx, gy = np.meshgrid(np.arange(x0, x1 + 1) + 0.5, np.arange(y0, y1 + 1) + 0.5)
            d = (y[1] - y[2]) * (x[0] - x[2]) + (x[2] - x[1]) * (y[0] - y[2])
            if abs(d) < 1e-9:
                continue
            w0 = ((y[1] - y[2]) * (gx - x[2]) + (x[2] - x[1]) * (gy - y[2])) / d
            w1 = ((y[2] - y[0]) * (gx - x[2]) + (x[0] - x[2]) * (gy - y[2])) / d
            w2 = 1 - w0 - w1
            inside = (w0 >= -1e-6) & (w1 >= -1e-6) & (w2 >= -1e-6)
            zz = w0 * z[0] + w1 * z[1] + w2 * z[2]
            sub = zbuf[y0:y1 + 1, x0:x1 + 1]
            upd = inside & (zz > sub)
            if not upd.any():
                continue
            sub[upd] = zz[upd]
            shade = 0.35 + 0.65 * max(float(n @ light), 0) + 0.1
            img[y0:y1 + 1, x0:x1 + 1][upd] = np.clip(color * shade, 0, 255)
            nbuf[y0:y1 + 1, x0:x1 + 1][upd] = int(round(n[0] * 4)) * 100 + int(round(n[1] * 4)) * 10 + int(round(n[2] * 4))
    # outlines where the surface direction or depth jumps
    edge = np.zeros((H, W), bool)
    for ax in (0, 1):
        dn = np.diff(nbuf, axis=ax) != 0
        dz = np.abs(np.diff(np.where(np.isinf(zbuf), -1e3, zbuf), axis=ax)) > 0.6
        e = dn | dz
        if ax == 0:
            edge[1:, :] |= e
        else:
            edge[:, 1:] |= e
    img[edge] = img[edge] * 0.45
    im = Image.fromarray(img.astype(np.uint8))
    dr = ImageDraw.Draw(im)
    try:
        font = ImageFont.truetype("DejaVuSans.ttf", 30)
    except OSError:
        font = ImageFont.load_default()
    dr.text((W / 2, 28), title, fill=(30, 30, 30), font=font, anchor="mm")
    im.save(path)


def main(out):
    os.makedirs(out, exist_ok=True)
    p = E.P
    b, l = E.base(p), E.lid(p)
    gy, c3 = E.boards(p)
    pl = E.plug_model(p)
    X0, X1, Y0, Y1, Z0, Z1 = E.outer(p)
    shell, lidc, metal, blue, purple = (95, 108, 120), (150, 162, 172), (205, 208, 212), (40, 100, 175), (110, 70, 190)
    render([(b, shell), (l, lidc), (pl, metal)], f"{out}/1-assembled-plug-end.png", 25, -140,
           f"Assembled: {X1-X0:.0f} x {Y1-Y0:.0f} x {Z1-Z0:.0f} mm body + 12 mm USB-A plug")
    render([(b, shell), (l, lidc), (pl, metal), (c3, purple)], f"{out}/2-rear-usb-c.png", 20, 30,
           "Rear: SuperMini USB-C opening for re-flashing")
    up = 16
    render([(b, shell), (pl, metal), (gy, blue), (c3.translate([0, 0, up * 0.5]), purple),
            (l.translate([0, 0, up]), lidc)], f"{out}/3-exploded.png", 30, -55,
           "Exploded: GY-521 on floor, SuperMini on ledges, snap lid")
    render([(b, shell), (pl, metal), (gy, blue), (c3, purple)], f"{out}/4-inside-lid-off.png", 60, -60,
           "Lid off: parts in place")
    render([(b, shell), (pl, metal), (gy, blue)], f"{out}/5-base-with-sensor.png", 60, -60,
           "Base with plug and GY-521 (SuperMini removed)")
    cut = E.box2(X0 - 20, X1 + 5, 0, Y1 + 5, -5, Z1 + 5)
    render([(b - cut, shell), (l - cut, lidc), (pl - cut, metal), (gy - cut, blue), (c3 - cut, purple)],
           f"{out}/6-section.png", 8, 80, "Section through the middle")
    lid_flipped = l.rotate([180, 0, 0])
    bb = lid_flipped.bounding_box()
    lid_flipped = lid_flipped.translate([0, Y1 - Y0 + 6 - bb[1] + Y0, -bb[2]])
    render([(b, shell), (lid_flipped, lidc)], f"{out}/7-print-layout.png", 45, -60,
           "Print as laid out: lid upside down, no supports")


if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else "renders")
