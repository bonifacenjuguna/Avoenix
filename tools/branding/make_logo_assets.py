#!/usr/bin/env python3
"""
Regenerates every Avoenix logo asset from ONE set of shapes and ONE colour gradient (the numbers below).

    python3 tools/branding/make_logo_assets.py        (run from the repository root; needs Pillow and numpy)

The logo (new in v0.0.3) is an upright A with an inner V and a bar, filled with a yellow-to-red gradient. The shapes were traced
from branding/source/avoenix-logo-original.png: one outline and two cut-outs (the holes). To change the logo, change POLYS / STOPS
(or replace the original and re-trace) and run this script: Android vectors, launcher and notification icons, website icons,
the website header mark, the README banner and the branding files all follow. The last lines print how closely the vectors match the artwork.
"""
import os, re
import numpy as np
from PIL import Image, ImageDraw

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
def p(*a): return os.path.join(ROOT, *a)

# ---- the logo: one outline and two holes, in the pixel space of the original 1254 x 1254 artwork -------------------------------
POLYS = [
    # outline of the whole mark
    [(627, 193), (397, 530), (166, 854), (302, 854), (440, 656), (721, 1034), (1169, 516), (1018, 517), (935, 623), (789, 426)],
    # hole: the triangle under the bar, inside the V
    [(581, 653), (806, 652), (855, 718), (737, 860)],
    # hole: the triangle at the top of the A
    [(521, 535), (626, 382), (732, 536)],
]
HOLES = (1, 2)

# the colour: a linear gradient, yellow on the left to red on the right, tilted 14 degrees (fraction along the gradient, RGB)
ANGLE = 14.0
STOPS = [(0.00, (255, 208, 0)), (0.16, (255, 176, 0)), (0.32, (255, 138, 0)), (0.48, (255, 70, 0)),
         (0.62, (255, 22, 0)), (0.80, (255, 4, 0)), (1.00, (255, 0, 0))]
TILE = (14, 14, 17)            # the dark tile behind the mark on website icons: the yellow-red mark shows on light and dark browser tabs alike
INK = (11, 11, 13)

XS = [x for poly in POLYS for x, _ in poly]; YS = [y for poly in POLYS for _, y in poly]
X0, X1, Y0, Y1 = min(XS), max(XS), min(YS), max(YS)
W, H = X1 - X0, Y1 - Y0                      # 1003 x 841
ASPECT = W / H
LONG = max(W, H)

def placed(size, cx, cy, fit="long"):
    """The shapes scaled so the mark's longest side (fit='long') or its height (fit='height') is `size`, centred on (cx, cy)."""
    s = size / (LONG if fit == "long" else H)
    ox, oy = cx - W * s / 2 - X0 * s, cy - H * s / 2 - Y0 * s
    return [[(x * s + ox, y * s + oy) for x, y in poly] for poly in POLYS]

def grad_line(polys):
    """Start and end of the gradient across the placed mark (through its centre, along ANGLE, reaching its far corners)."""
    xs = [x for poly in polys for x, _ in poly[:len(polys[0])]] if False else [x for x, _ in polys[0]]
    ys = [y for _, y in polys[0]]
    cx, cy = (min(xs) + max(xs)) / 2, (min(ys) + max(ys)) / 2
    dx, dy = np.cos(np.radians(ANGLE)), np.sin(np.radians(ANGLE))
    half = ((max(xs) - min(xs)) * abs(dx) + (max(ys) - min(ys)) * abs(dy)) / 2
    return cx - dx * half, cy - dy * half, cx + dx * half, cy + dy * half

def num(v): return f"{v:.2f}".rstrip("0").rstrip(".")
def path_d(polys, sep=" "):
    return sep.join("M" + " L".join(f"{num(x)},{num(y)}" for x, y in poly) + " Z" for poly in polys)
def hexc(rgb, a=255): return "#%02X%02X%02X%02X" % (a, *rgb)
def hex6(rgb): return "#%02X%02X%02X" % rgb

def write(rel, text):
    path = p(*rel.split("/")); os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8", newline="\n") as f: f.write(text)
    print("wrote", rel)

# ---- Android vector drawables ----------------------------------------------------------------------------------------------------
def android_vector(viewport, longest, tint=None):
    """tint = an #AARRGGBB colour for a single-colour mark, or None for the gradient."""
    pl = placed(longest, viewport / 2, viewport / 2)
    head = (f'<?xml version="1.0" encoding="utf-8"?>\n<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
            f'    xmlns:aapt="http://schemas.android.com/aapt"\n'
            f'    android:width="{viewport}dp"\n    android:height="{viewport}dp"\n    android:viewportWidth="{viewport}"\n    android:viewportHeight="{viewport}">\n')
    d = path_d(pl)
    if tint:
        return head + f'    <path\n        android:fillColor="{tint}"\n        android:fillType="evenOdd"\n        android:pathData="{d}" />\n</vector>\n'
    x0, y0, x1, y1 = grad_line(pl)
    items = "\n".join(f'            <item android:offset="{o}" android:color="{hexc(c)}" />' for o, c in STOPS)
    return head + (f'    <path\n        android:fillType="evenOdd"\n        android:pathData="{d}">\n        <aapt:attr name="android:fillColor">\n'
                   f'            <gradient\n                android:type="linear"\n                android:startX="{num(x0)}" android:startY="{num(y0)}"\n'
                   f'                android:endX="{num(x1)}" android:endY="{num(y1)}">\n{items}\n            </gradient>\n        </aapt:attr>\n    </path>\n</vector>\n')

# In-app mark and notification small icon: 24dp, a single tintable colour (the system and the app colour it), 2dp of air all round.
write("app/src/main/res/drawable/ic_logo.xml", android_vector(24, 20, "#FFFFFFFF"))
# The same mark in its own colours, for places that show it as a picture (About).
write("app/src/main/res/drawable/ic_logo_color.xml", android_vector(24, 20))
# Adaptive launcher icon: 108dp canvas, only the inner 66dp circle is guaranteed visible, so the mark's diagonal stays inside it.
write("app/src/main/res/drawable/ic_launcher_fg.xml", android_vector(108, 46))                       # gradient mark on the white launcher tile
write("app/src/main/res/drawable/ic_launcher_bg.xml", '<?xml version="1.0" encoding="utf-8"?>\n<vector xmlns:android="http://schemas.android.com/apk/res/android"\n    android:width="108dp"\n    android:height="108dp"\n    android:viewportWidth="108"\n    android:viewportHeight="108">\n    <path\n        android:fillColor="#FFFFFFFF"\n        android:pathData="M0,0h108v108h-108z" />\n</vector>\n')
write("app/src/main/res/drawable/ic_launcher_mono.xml", android_vector(108, 46, "#FFFFFFFF"))       # themed icon: a silhouette, the launcher colours it
# Splash screen mark: 288dp canvas, the system only guarantees the inner 192dp circle, so the mark's diagonal stays inside it.
# One full-colour drawable for every theme: yellow-red reads on the light, dark and AMOLED splash backgrounds alike.
write("app/src/main/res/drawable/splash_logo.xml", android_vector(288, 124))

# ---- SVGs (tight viewBox, mark 100 units tall) ------------------------------------------------------------------------------------
unit = placed(100, 0, 0, "height")
ux0 = min(x for poly in unit for x, _ in poly); uy0 = min(y for poly in unit for _, y in poly)
unit = [[(x - ux0, y - uy0) for x, y in poly] for poly in unit]
UW = W * 100 / H
def stops_xml(items): return "".join(f'<stop offset="{o}" stop-color="{c}"/>' for o, c in items)
def svg(fill, label="Avoenix logo", gradient_id=None):
    defs = ""
    if gradient_id:
        x0, y0, x1, y1 = grad_line(unit)
        defs = (f'<defs><linearGradient id="{gradient_id}" gradientUnits="userSpaceOnUse" x1="{num(x0)}" y1="{num(y0)}" x2="{num(x1)}" y2="{num(y1)}">'
                f'{stops_xml([(o, hex6(c)) for o, c in STOPS])}</linearGradient></defs>')
    return (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {num(UW)} 100" role="img" aria-label="{label}">{defs}'
            f'<path fill="{fill}" fill-rule="evenodd" d="{path_d(unit)}"/></svg>\n')
write("branding/avoenix-logo.svg", svg("url(#avoenix)", gradient_id="avoenix"))
write("branding/avoenix-logo-black.svg", svg(hex6(INK)))
write("branding/avoenix-logo-white.svg", svg("#FFFFFF"))

# ---- raster helpers (supersampled so edges are smooth) -----------------------------------------------------------------------------
SS = 4
def mark_mask(size, longest, cx=None, cy=None):
    w, h = size
    img = Image.new("L", (w * SS, h * SS), 0); d = ImageDraw.Draw(img)
    pl = placed(longest * SS, (cx if cx is not None else w / 2) * SS, (cy if cy is not None else h / 2) * SS)
    for i, poly in enumerate(pl): d.polygon(poly, fill=0 if i in HOLES else 255)
    return img.resize((w, h), Image.LANCZOS)

def gradient_rgb(size, longest, cx=None, cy=None):
    w, h = size
    pl = placed(longest, cx if cx is not None else w / 2, cy if cy is not None else h / 2)
    x0, y0, x1, y1 = grad_line(pl)
    y, x = np.mgrid[0:h, 0:w].astype(float)
    dx, dy = x1 - x0, y1 - y0
    t = np.clip(((x + .5 - x0) * dx + (y + .5 - y0) * dy) / (dx * dx + dy * dy), 0, 1)
    offs = [o for o, _ in STOPS]
    rgb = np.stack([np.interp(t, offs, [c[k] for _, c in STOPS]) for k in range(3)], -1)
    return Image.fromarray(rgb.astype(np.uint8), "RGB")

def mark_layer(size, longest, mode, cx=None, cy=None):
    """The mark as an RGBA picture on a transparent background. mode = 'color' (the gradient) or an (r, g, b) single colour."""
    w, h = size
    base = gradient_rgb(size, longest, cx, cy) if mode == "color" else Image.new("RGB", size, mode)
    im = base.convert("RGBA"); im.putalpha(mark_mask(size, longest, cx, cy))
    return im

def transparent_mark(path, width, mode):
    h = round(width / ASPECT)
    mark_layer((width, h), width, mode).save(path, optimize=True); print("wrote", os.path.relpath(path, ROOT))

def tile(px, rounded):
    bg = Image.new("RGBA", (px, px), TILE + (255,))
    if rounded:
        big = Image.new("L", (px * SS, px * SS), 0)
        ImageDraw.Draw(big).rounded_rectangle([0, 0, px * SS - 1, px * SS - 1], radius=round(px * SS * 0.22), fill=255)
        bg.putalpha(big.resize((px, px), Image.LANCZOS))
    return bg

def icon(path, px, rounded, ratio=0.62):
    bg = tile(px, rounded); bg.alpha_composite(mark_layer((px, px), px * ratio, "color")); bg.save(path, optimize=True)
    print("wrote", os.path.relpath(path, ROOT))

# ---- branding PNGs -----------------------------------------------------------------------------------------------------------------
transparent_mark(p("branding", "avoenix-logo-transparent-1024w.png"), 1024, "color")
transparent_mark(p("branding", "avoenix-logo-white-transparent.png"), 801, (255, 255, 255))
transparent_mark(p("branding", "avoenix-logo-white-transparent-1024w.png"), 1024, (255, 255, 255))
transparent_mark(p("branding", "avoenix-logo-black-transparent-1024w.png"), 1024, INK)
# Google Play listing icon: 512 x 512, full bleed (Play applies its own mask). White tile with the colour mark, same as the launcher icon.
bg = Image.new("RGBA", (512, 512), (255, 255, 255, 255)); bg.alpha_composite(mark_layer((512, 512), 512 * 0.6, "color"))
bg.convert("RGB").save(p("branding", "play-store-icon-512.png"), optimize=True); print("wrote branding/play-store-icon-512.png")

# ---- website -----------------------------------------------------------------------------------------------------------------------
# Website icons sit on a dark tile: a yellow-red mark straight on a transparent background vanishes on a light browser tab (the yellow)
# and a white tile vanishes on a light page, so the tile is dark and the mark always has contrast.
A = p("legal", "site", "assets")
icon(os.path.join(A, "icon-512.png"), 512, True)
icon(os.path.join(A, "favicon.png"), 64, True, 0.7)
icon(os.path.join(A, "apple-touch-icon.png"), 180, False, 0.6)
# favicon.ico: browsers, bookmarks and search engines ask for /favicon.ico by default. 16/32/48/64 px in one file.
_src = os.path.join(A, "_favicon_src.png"); icon(_src, 256, True, 0.7)
Image.open(_src).save(p("legal", "site", "favicon.ico"), sizes=[(16, 16), (32, 32), (48, 48), (64, 64)]); os.remove(_src)
print("wrote legal/site/favicon.ico")
transparent_mark(os.path.join(A, "logo.png"), 801, "color")

# header mark (inline SVG; its four colours come from CSS variables --lg0..--lg3 so it is deeper on light pages) and its size in the stylesheet
build = p("legal", "site", "build.mjs"); src = open(build, encoding="utf-8").read()
gx0, gy0, gx1, gy1 = grad_line(unit)
hs = [(0.0, "--lg0"), (0.34, "--lg1"), (0.62, "--lg2"), (1.0, "--lg3")]
hstops = "".join(f'<stop offset="{o}" style="stop-color:var({v})"/>' for o, v in hs)
logo = (f"""const LOGO = '<svg class="logo" viewBox="0 0 {num(UW)} 100" aria-hidden="true"><defs><linearGradient id="avlg" gradientUnits="userSpaceOnUse" """
        f"""x1="{num(gx0)}" y1="{num(gy0)}" x2="{num(gx1)}" y2="{num(gy1)}">{hstops}</linearGradient></defs>"""
        f"""<path fill="url(#avlg)" fill-rule="evenodd" d="{path_d(unit)}"/></svg>';""")
src, n = re.subn(r"^const LOGO = .*$", lambda m: logo, src, count=1, flags=re.M); assert n == 1
open(build, "w", encoding="utf-8", newline="\n").write(src); print("updated legal/site/build.mjs")
css = p("legal", "site", "style.css"); s = open(css, encoding="utf-8").read()
s, n = re.subn(r"\.brand \.logo \{[^}]*\}", ".brand .logo { width: 26px; height: 22px; }", s, count=1); assert n == 1
DARK_LG = "--lg0: #ffd400; --lg1: #ffa000; --lg2: #ff4a00; --lg3: #ff0a00;"
LIGHT_LG = "--lg0: #f2a900; --lg1: #ff8200; --lg2: #f03300; --lg3: #d90000;"
if "--lg0" not in s:
    assert s.count("--hot: #ef4a2b;") == 1 and s.count("--hot: #d93a1c;") == 2
    s = s.replace("--hot: #ef4a2b;", "--hot: #ef4a2b; " + DARK_LG).replace("--hot: #d93a1c;", "--hot: #d93a1c; " + LIGHT_LG)
open(css, "w", encoding="utf-8", newline="\n").write(s); print("updated legal/site/style.css")

# ---- README banner (the mark is drawn as vectors, on the dark banner, in its own colours) -----------------------------------------
ban = p("branding", "readme", "banner.svg"); s = open(ban, encoding="utf-8").read()
bp = placed(250, 230, 212)
bx0, by0, bx1, by1 = grad_line(bp)
grad = (f'<linearGradient id="mark" gradientUnits="userSpaceOnUse" x1="{num(bx0)}" y1="{num(by0)}" x2="{num(bx1)}" y2="{num(by1)}">'
        f'{stops_xml([(o, hex6(c)) for o, c in STOPS])}</linearGradient>')
if 'id="mark"' in s: s = re.sub(r'<linearGradient id="mark".*?</linearGradient>', lambda m: grad, s, count=1, flags=re.S)
else: s = s.replace("</defs>", grad + "\n</defs>", 1)
mark = f'<path fill="url(#mark)" fill-rule="evenodd" d="{path_d(bp)}"/>'
s, n = re.subn(r'<path fill="(?:#fff|url\(#mark\))"[^>]*? d="M[^"]*"\s*/>', lambda m: mark, s, count=1)
assert n == 1, "banner mark not found"
open(ban, "w", encoding="utf-8", newline="\n").write(s); print("updated branding/readme/banner.svg")

# ---- check: the vector shapes reproduce the original artwork ---------------------------------------------------------------------
orig = p("branding", "source", "avoenix-logo-original.png")
if os.path.exists(orig):
    a = np.array(Image.open(orig).convert("RGB")).astype(float)
    g = (1 - a.min(axis=2) / 255) > 0.5
    im = Image.new("L", (1254, 1254), 0); d = ImageDraw.Draw(im)
    for i, poly in enumerate(POLYS): d.polygon(poly, fill=0 if i in HOLES else 255)
    m = np.array(im) > 127
    print(f"shape match with the original artwork: {(g & m).sum() / (g | m).sum():.4f} (1.0 = identical)")
