# Avoenix branding

The logo (new in v0.0.3) is an upright **A** with a **V** and a bar locked inside it, filled with a gradient from yellow to red. It is one outline and two cut-outs (the two small triangles), so it is a single vector shape.

| File | Use |
|---|---|
| `source/avoenix-logo-original.png` | The original artwork the vector was traced from (white background). Keep as the reference; do not use in the app. |
| `avoenix-logo.svg` | The logo in its own colours (yellow to red gradient), tight viewBox. The one to use wherever colour is allowed. |
| `avoenix-logo-black.svg`, `avoenix-logo-white.svg` | Single-colour vector logos for one-colour printing, stamps, watermarks and the like. Black for light backgrounds, white for dark. |
| `avoenix-logo-transparent-1024w.png` | The coloured logo on a transparent background, for places that cannot use SVG. |
| `avoenix-logo-white-transparent.png` (801 w), `-1024w.png`, `avoenix-logo-black-transparent-1024w.png` | Single-colour transparent PNGs. |
| `play-store-icon-512.png` | 512 x 512 icon for the Google Play listing (white tile, coloured logo, same as the launcher icon; full bleed, Play applies its own mask). |
| `readme/banner.svg` | README banner. The logo is drawn as vectors inside it, in its own colours on the dark banner. |
| `avoenix-mascot.png`, `avoenix-avatar-preview.png` | The mascot **Avo** (the friendly thumbs-up phoenix, from v0.0.2). Not the logo. |

## One source of truth

Every logo asset is generated from the same outline, two cut-outs and one gradient by `tools/branding/make_logo_assets.py`:

```
python3 tools/branding/make_logo_assets.py      # from the repository root; needs Pillow and numpy
```

It rewrites:

* `app/src/main/res/drawable/ic_logo.xml` (single-colour, tintable: in-app mark, overlay handle, notification small icon) and `ic_logo_color.xml` (the same mark in its own colours, used on the About screen)
* `app/src/main/res/drawable/splash_logo.xml` (splash screen mark, full colour on every theme; the backgrounds and themes are in `values/colors.xml` and `values/themes.xml`)
* `app/src/main/res/drawable/ic_launcher_fg.xml`, `ic_launcher_mono.xml` (adaptive and themed launcher icon), and `ic_launcher_bg.xml` (solid white; the launcher mark is coloured on it, the themed icon is a single-colour silhouette that the launcher tints)
* `branding/*.svg`, `branding/*.png`, `branding/readme/banner.svg`
* `legal/site/assets/` (`icon-512.png`, `favicon.png`, `apple-touch-icon.png`, `logo.png`) and `legal/site/favicon.ico` (16, 32, 48 and 64 px), the header mark in `legal/site/build.mjs` and its size in `legal/site/style.css`

### Why the website icons have a dark tile

A yellow-to-red mark on a transparent background disappears on some browser tabs (the yellow on a light tab), and a white tile disappears on a light page. So `favicon.ico`, `favicon.png`, `apple-touch-icon.png` and `icon-512.png` put the mark on a dark rounded tile, which stands out on light and dark tabs alike. The site header mark takes its four gradient colours from CSS variables (`--lg0` to `--lg3` in `legal/site/style.css`), deeper on light pages and brighter on dark ones.

To change the logo, replace the original, re-trace the outline into `POLYS` (and the colours into `STOPS`) in the script and run it. The script prints how closely the vector matches the artwork. Do not edit the generated files by hand.

## Rules for using the logo

* Do not stretch, rotate, recolour, outline or add effects. Use the coloured logo; use the black or white version only where one colour is all you have.
* Put the coloured logo on white, on near-black or on a dark tile. Avoid yellow, orange or red backgrounds.
* Keep clear space around it of at least one quarter of its height.
* Minimum size: 16 px tall on screens.
* The logo is covered by the brand terms in `legal/app/brand-and-trademarks.md`.
