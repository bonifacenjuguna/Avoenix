#!/usr/bin/env python3
"""
Regenerates every Avoenix logo asset from ONE set of shapes (the three polygons below).

    python3 tools/branding/make_logo_assets.py        (run from the repository root; needs Pillow and numpy)

The shapes were traced from branding/source/avoenix-logo-original.png and tidied. To change the logo, change POLYS
(or the three numbers in the original) and run this script: Android vectors, launcher and notification icons, website
icons, the website header mark, the README banner and the branding files all follow.
"""
import os, re, sys
import numpy as np
from PIL import Image, ImageDraw

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
def p(*a): return os.path.join(ROOT, *a)

# ---- the logo: three filled shapes, in the pixel space of the original 1254 x 1254 artwork --------------------------------
POLYS = [
    # the upright A with its inner cut-out
    [(452.8, 734.0), (626.0, 424.4), (761.0, 656.2), (804.4, 589.0), (626.0, 277.3), (366.6, 734.0)],
    # the V (a second A, turned over) that links into it
    [(691.8, 946.0), (960.0, 540.1), (861.0, 540.8), (689.0, 811.1), (598.0, 662.8), (511.0, 662.7)],
    # the bar between them
    [(533.2, 632.0), (574.0, 562.5), (675.0, 562.5), (715.4, 632.0)],
]
XS = [x for poly in POLYS for x, _ in poly]; YS = [y for poly in POLYS for _, y in poly]
X0, X1, Y0, Y1 = min(XS), max(XS), min(YS), max(YS)
W, H = X1 - X0, Y1 - Y0                      # 593.4 x 668.7
ASPECT = W / H

def placed(height, cx, cy):
    """The polygons scaled so the mark is `height` tall and centred on (cx, cy)."""
    s = height / H
    ox, oy = cx - W * s / 2 - X0 * s, cy - H * s / 2 - Y0 * s
    return [[(x * s + ox, y * s + oy) for x, y in poly] for poly in POLYS]

def num(v): return f"{v:.2f}".rstrip("0").rstrip(".")
def path_d(polys, sep=" "):
    return sep.join("M" + " L".join(f"{num(x)},{num(y)}" for x, y in poly) + " Z" for poly in polys)

def write(rel, text):
    path = p(*rel.split("/")); os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8", newline="\n") as f: f.write(text)
    print("wrote", rel)

# ---- Android vector drawables ---------------------------------------------------------------------------------------------
def android_vector(viewport, height, tint="#FFFFFFFF"):
    d = path_d(placed(height, viewport / 2, viewport / 2))
    return (f'<?xml version="1.0" encoding="utf-8"?>\n<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
            f'    android:width="{viewport}dp"\n    android:height="{viewport}dp"\n    android:viewportWidth="{viewport}"\n    android:viewportHeight="{viewport}">\n'
            f'    <path\n        android:fillColor="{tint}"\n        android:pathData="{d}" />\n</vector>\n')

# In-app mark and notification small icon: 24dp, 2dp of air above and below.
write("app/src/main/res/drawable/ic_logo.xml", android_vector(24, 20))
# Adaptive launcher icon: 108dp canvas, only the inner 66dp circle is guaranteed visible, so the mark's diagonal stays inside it.
write("app/src/main/res/drawable/ic_launcher_fg.xml", android_vector(108, 48, "#FF000000"))   # black mark on the white launcher tile
write("app/src/main/res/drawable/ic_launcher_bg.xml", '<?xml version="1.0" encoding="utf-8"?>\n<vector xmlns:android="http://schemas.android.com/apk/res/android"\n    android:width="108dp"\n    android:height="108dp"\n    android:viewportWidth="108"\n    android:viewportHeight="108">\n    <path\n        android:fillColor="#FFFFFFFF"\n        android:pathData="M0,0h108v108h-108z" />\n</vector>\n')
write("app/src/main/res/drawable/ic_launcher_mono.xml", android_vector(108, 48))
# Splash screen mark: 288dp canvas, the system only guarantees the inner 192dp circle, so the mark's diagonal stays inside it.
# splash_logo is black by day and white by night (device default); the _black / _white pair is for the in-app theme choice.
write("app/src/main/res/drawable/splash_logo.xml", android_vector(288, 128, "#FF0B0B0D"))
write("app/src/main/res/drawable-night/splash_logo.xml", android_vector(288, 128, "#FFFFFFFF"))
write("app/src/main/res/drawable/splash_logo_black.xml", android_vector(288, 128, "#FF0B0B0D"))
write("app/src/main/res/drawable/splash_logo_white.xml", android_vector(288, 128, "#FFFFFFFF"))

# ---- SVGs (tight viewBox, mark 100 units tall) ----------------------------------------------------------------------------
unit = placed(100, 0, 0)
ux0 = min(x for poly in unit for x, _ in poly); uy0 = min(y for poly in unit for _, y in poly)
unit = [[(x - ux0, y - uy0) for x, y in poly] for poly in unit]
UW = W * 100 / H
def svg(fill, label="Avoenix logo"):
    return (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {num(UW)} 100" role="img" aria-label="{label}">'
            f'<path fill="{fill}" d="{path_d(unit)}"/></svg>\n')
write("branding/avoenix-logo-black.svg", svg("#0B0B0D"))
write("branding/avoenix-logo-white.svg", svg("#FFFFFF"))

# ---- raster helpers (supersampled so edges are smooth) ---------------------------------------------------------------------
SS = 4
def mark_mask(size, height, cx=None, cy=None):
    w, h = size
    img = Image.new("L", (w * SS, h * SS), 0); d = ImageDraw.Draw(img)
    for poly in placed(height * SS, (cx if cx is not None else w / 2) * SS, (cy if cy is not None else h / 2) * SS):
        d.polygon(poly, fill=255)
    return img.resize((w, h), Image.LANCZOS)

def gradient(size, c0, c1, angle="tl-br"):
    w, h = size
    y, x = np.mgrid[0:h, 0:w].astype(float)
    t = (x / max(w - 1, 1) + y / max(h - 1, 1)) / 2 if angle == "tl-br" else ((w - 1 - x) / max(w - 1, 1) + y / max(h - 1, 1)) / 2
    c0, c1 = np.array(c0, float), np.array(c1, float)
    return Image.fromarray((c0 + (c1 - c0) * t[..., None]).astype(np.uint8), "RGB")

def transparent_mark(path, width, rgb):
    h = round(width / ASPECT)
    m = mark_mask((width, h), h)
    im = Image.new("RGBA", (width, h), rgb + (0,)); im.putalpha(m)
    im.save(path, optimize=True); print("wrote", os.path.relpath(path, ROOT))

def icon(path, px, rounded, height_ratio=0.56):
    bg = gradient((px, px), (255, 138, 26), (239, 78, 42)).convert("RGBA")
    if rounded:
        big = Image.new("L", (px * SS, px * SS), 0)
        ImageDraw.Draw(big).rounded_rectangle([0, 0, px * SS - 1, px * SS - 1], radius=round(px * SS * 0.22), fill=255)
        bg.putalpha(big.resize((px, px), Image.LANCZOS))
    white = Image.new("RGBA", (px, px), (255, 255, 255, 255)); white.putalpha(mark_mask((px, px), px * height_ratio))
    bg.alpha_composite(white); bg.save(path, optimize=True); print("wrote", os.path.relpath(path, ROOT))

# ---- branding PNGs ---------------------------------------------------------------------------------------------------------
transparent_mark(p("branding", "avoenix-logo-white-transparent.png"), 801, (255, 255, 255))
transparent_mark(p("branding", "avoenix-logo-white-transparent-1024w.png"), 1024, (255, 255, 255))
transparent_mark(p("branding", "avoenix-logo-black-transparent-1024w.png"), 1024, (11, 11, 13))
# Google Play listing icon: 512 x 512, full bleed (Play applies its own mask). White tile with the black mark, same as the launcher icon.
bg = Image.new("RGBA", (512, 512), (255, 255, 255, 255))
w = Image.new("RGBA", (512, 512), (0, 0, 0, 255)); w.putalpha(mark_mask((512, 512), 512 * 0.54)); bg.alpha_composite(w)
bg.convert("RGB").save(p("branding", "play-store-icon-512.png"), optimize=True); print("wrote branding/play-store-icon-512.png")

# ---- website ---------------------------------------------------------------------------------------------------------------
A = p("legal", "site", "assets")
icon(os.path.join(A, "icon-512.png"), 512, True)
icon(os.path.join(A, "favicon.png"), 64, True, 0.62)
icon(os.path.join(A, "apple-touch-icon.png"), 180, False)
# favicon.ico: browsers, bookmarks and search engines ask for /favicon.ico by default. 16/32/48/64 px in one file.
_src = os.path.join(A, "_favicon_src.png"); icon(_src, 256, True, 0.62)
Image.open(_src).save(p("legal", "site", "favicon.ico"), sizes=[(16, 16), (32, 32), (48, 48), (64, 64)]); os.remove(_src)
print("wrote legal/site/favicon.ico")
transparent_mark(os.path.join(A, "logo.png"), 801, (255, 255, 255))

# header mark (inline SVG that takes the page's accent colour) and its size in the stylesheet
build = p("legal", "site", "build.mjs"); src = open(build, encoding="utf-8").read()
logo = f"""const LOGO = '<svg class="logo" viewBox="0 0 {num(UW)} 100" aria-hidden="true"><path fill="currentColor" d="{path_d(unit)}"/></svg>';"""
src, n = re.subn(r"^const LOGO = .*$", lambda m: logo, src, count=1, flags=re.M); assert n == 1
open(build, "w", encoding="utf-8", newline="\n").write(src); print("updated legal/site/build.mjs")
css = p("legal", "site", "style.css"); s = open(css, encoding="utf-8").read()
s, n = re.subn(r"\.brand \.logo \{[^}]*\}", ".brand .logo { width: 22px; height: 25px; color: var(--accent); }", s, count=1); assert n == 1
open(css, "w", encoding="utf-8", newline="\n").write(s); print("updated legal/site/style.css")

# ---- README banner (the mark is drawn as vectors now, not an embedded picture) -------------------------------------------------
ban = p("branding", "readme", "banner.svg"); s = open(ban, encoding="utf-8").read()
mark = f'<path fill="#fff" d="{path_d(placed(236, 230, 212))}"/>'
s, n = re.subn(r'<image [^>]*href="data:image/png;base64,[^"]*"\s*/>', lambda m: mark, s, count=1); 
if n == 0:  # already vector from an earlier run: swap the previous mark
    s, n = re.subn(r'<path fill="#fff" d="M[^"]*"/>', lambda m: mark, s, count=1)
assert n == 1, "banner mark not found"
open(ban, "w", encoding="utf-8", newline="\n").write(s); print("updated branding/readme/banner.svg")

# ---- check: the vector shapes reproduce the original artwork -------------------------------------------------------------------
orig = p("branding", "source", "avoenix-logo-original.png")
if os.path.exists(orig):
    g = np.array(Image.open(orig).convert("L")) < 128
    mine = np.array(Image.new("L", (1254 * 2, 1254 * 2), 0))
    im = Image.new("L", (1254, 1254), 0); d = ImageDraw.Draw(im)
    for poly in POLYS: d.polygon(poly, fill=255)
    m = np.array(im) > 127
    print(f"shape match with the original artwork: {(g & m).sum() / (g | m).sum():.4f} (1.0 = identical)")
