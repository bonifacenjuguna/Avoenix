# Avoenix branding

The logo is two interlocking arrowheads: an upright **A** and a **V** (an A turned over), joined by a bar. It is made of three filled shapes.

| File | Use |
|---|---|
| `source/avoenix-logo-original.png` | The original artwork the vector was traced from. Keep as the reference; do not use in the app. |
| `avoenix-logo-black.svg`, `avoenix-logo-white.svg` | Vector logo, tight viewBox. Black for light backgrounds, white for dark. |
| `avoenix-logo-white-transparent.png` (801 w), `-1024w.png`, `avoenix-logo-black-transparent-1024w.png` | Transparent PNGs for places that cannot use SVG. |
| `play-store-icon-512.png` | 512 x 512 icon for the Google Play listing (white tile, black logo, same as the launcher icon; full bleed, Play applies its own mask). |
| `readme/banner.svg` | README banner. The logo is drawn as vectors inside it. |
| `avoenix-mascot.png`, `avoenix-avatar-preview.png` | The mascot **Avo** (the friendly thumbs-up phoenix, from v0.0.2). Not the logo. |

## One source of truth

Every logo asset is generated from the same three polygons by `tools/branding/make_logo_assets.py`:

```
python3 tools/branding/make_logo_assets.py      # from the repository root; needs Pillow and numpy
```

It rewrites:

* `app/src/main/res/drawable/ic_logo.xml` (in-app mark, overlay handle, notification small icon)
* `app/src/main/res/drawable/splash_logo*.xml` and `drawable-night/splash_logo.xml` (splash screen mark; colours and themes are in `values/colors.xml` and `values/themes.xml`)
* `app/src/main/res/drawable/ic_launcher_fg.xml`, `ic_launcher_mono.xml` (adaptive and themed launcher icon), and `ic_launcher_bg.xml` (solid white; the launcher mark is black on it, the themed icon stays a single tint)
* `branding/*.svg`, `branding/*.png`, `branding/readme/banner.svg`
* `legal/site/assets/` (`icon-512.png`, `favicon.png`, `apple-touch-icon.png`, `logo.png`) and `legal/site/favicon.ico` (16, 32, 48 and 64 px), the header mark in `legal/site/build.mjs` and its size in `legal/site/style.css`

To change the logo, edit `POLYS` in the script and run it. Do not edit the generated files by hand.

## Rules for using the logo

* Do not stretch, rotate, recolour, outline or add effects. Use the black or white version, or the app accent on the website header.
* Keep clear space around it of at least one quarter of its height.
* Minimum size: 16 px tall on screens.
* The logo is covered by the brand terms in `legal/app/brand-and-trademarks.md`.
