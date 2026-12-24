# Kerala Explorer brand mark: "Canopy on the Current"

This folder holds the master artwork and the usage rules for the Kerala Explorer launcher mark. The mark has two parts:

- an asymmetric canopy, inspired by a houseboat roof;
- a thick wave below it that rises towards the upper right, which is the direction of travel.

A transparent gap separates the two parts.

| File | Contents |
|---|---|
| `kerala-explorer-mark.svg` | Master mark: Tiger Orange `#FF8C00` on transparent. It is the source for the Android adaptive-icon foreground. |
| `kerala-explorer-icon.svg` | The full launcher icon: the mark on an AMOLED Black `#000000` square, 108 × 108. |
| `kerala-explorer-mark-monochrome.svg` | The monochrome (themed-icon) silhouette. Only its alpha matters; the `#FFFFFF` fill is a placeholder. |
| `tools/` | The geometry and consistency checker (`check_mark.py`) and its instructions. |

All three SVGs are editable vector sources. They use a 108 × 108 viewBox, the Android adaptive-icon canvas in dp, with absolute path commands and no transforms. Use them as the starting point for any future export. Do not trace them from a bitmap.

The horizontal wordmark (the mark plus "Kerala Explorer") is not defined yet. It will be added in a later branding task.

## Provenance

- The artwork is original. It was drawn for Kerala Explorer from simple geometry: cubic and quadratic Bézier curves and one round-capped stroke.
- It is not traced or derived from any photograph, logo, stock art or other third-party image.
- It does not use, adapt or imitate any Kerala Tourism, KTDC or other government or tourism-board branding.
- It was compared visually against the publicly displayed Kerala Tourism and KTDC marks during concept validation, and no confusing similarity was found. That comparison was not a legal trademark clearance.
- The approved concept is "v3", selected by the project owner after concept validation in December 2026.
- The Android implementation is `android/app/src/main/res/drawable/ic_launcher_foreground.xml`, used by `android/app/src/main/res/mipmap-anydpi/ic_launcher.xml`. It reproduces these masters exactly, and `tools/check_mark.py` verifies this.

## Colours

| Role | Name | Value | Android resource |
|---|---|---|---|
| Mark | Tiger Orange | `#FF8C00` | `@color/ke_tiger_orange` |
| Icon background | AMOLED Black | `#000000` | `@color/ke_black` |

The mark is a single flat colour, with no gradients, shadows or outlines. Do not recolour the full-colour icon. The only permitted variants are the monochrome silhouette (described below) and the system's own tinting of that silhouette.

## Geometry and adaptive safe zone

- **Canvas:** 108 × 108 dp, centre (54, 54). Launchers show the central 72 × 72 dp. The outer 18 dp on each side is reserved for mask shapes and for parallax and pulse motion.
- **Safe zone:** a 66 dp circle (radius 33 dp) around the centre. The whole mark lies inside it, including the outer edge of the wave stroke, so no OEM mask can crop it. Circle, squircle, rounded-square and teardrop masks were all checked.

The measured geometry is:

| Measurement | Value |
|---|---|
| Canopy, farthest point from the centre | 26.08 dp |
| Wave edge, farthest point from the centre | 32.65 dp (the limit is 33) |
| Mark size | 62.5 × 33.1 dp (x 24.0–86.5, y 37.6–70.6) |
| Wave band | a 7 dp stroke with round caps and joins |
| Gap between canopy and wave | 4.47 dp minimum (the target is at least 4 dp) |

- **Do not scale the mark up inside the adaptive canvas.** The wave is already 0.35 dp from the edge of the safe zone.

## Minimum display size

- **Launcher and in-app icon:** the mark stays legible down to 24 px, and the canopy-and-wave silhouette is clear at 32 px and above.
  - Recommended minimum: 32 px, or 24 dp at mdpi.
  - Hard minimum: 24 px.
- At about 18 px, the gap between the canopy and the wave starts to soften, although the silhouette is still recognisable. Do not use the mark below 24 px, for example as a favicon at 16 px. A simplified small-size variant would need separate owner approval.

## Exporting

- **Android:** use the vector drawable only, and add no bitmaps. If the artwork changes with owner approval:
  1. Copy the path data from `kerala-explorer-mark.svg` into `ic_launcher_foreground.xml` unchanged.
  2. Keep the canopy as a fill, and keep the wave as a 7-wide stroke with `strokeLineCap` and `strokeLineJoin` set to `round`.
  3. Run the checker.
- **Bitmaps for other uses** (store listing or documents): render `kerala-explorer-icon.svg` or `kerala-explorer-mark.svg` directly at the target pixel size. Do not upscale a smaller bitmap. Store-listing assets are a separate task and are not defined here.

## Clear space

- When the mark is used on its own, outside the launcher, keep clear space on every side equal to **25% of the mark's height**, about 8 dp at the master size.
- Keep text, other logos and busy image detail out of that area.
- The launcher icon gets its clear space from the adaptive-icon padding, so it needs no extra margin.

## Monochrome treatment

- **Android 13+ themed icons:** the `<monochrome>` layer of `ic_launcher.xml` reuses the foreground drawable. Android uses only its alpha channel and tints it with the user's wallpaper-derived colours, so the silhouette has to work in any single colour.
- **Single-colour print or UI:** use `kerala-explorer-mark-monochrome.svg` filled with one solid colour.
  - On dark backgrounds, use white.
  - On light backgrounds, use black or AMOLED Black.
  - Never use two tones, outlines or partial opacity.

## Transparency requirements

- The mark masters and the Android foreground must stay transparent everywhere except the two shapes.
- The gap between the canopy and the wave, and the space around the mark, must be true transparency. Never paint them black.
  - If they were painted black, the monochrome layer would turn into a solid square, because the alpha would be filled.
  - The mark would also break on any background other than black.
- The background colour lives only in the adaptive icon's `<background>` layer and in `kerala-explorer-icon.svg`.

## Design restrictions

- Do not redesign, simplify, re-proportion or reinterpret the mark without owner approval. In particular:
  - keep the wave as a round-capped stroke;
  - keep the canopy asymmetric;
  - keep the gap.
- Do not add lettering, the app name, initials or a tagline to the icon.
- Do not add Kerala Tourism or KTDC visual elements, for example:
  - palm trees;
  - thin multi-line water strokes;
  - the green-and-blue tourism palette;
  - hand-lettered "kerala" wordmarks;
  - floral sprays.
- Do not suggest government or tourism-board affiliation. Kerala Explorer is an independent app.
- Do not use stock, photographic or AI-generated imagery in the mark.
- Do not ship density-specific launcher PNGs or a separate `roundIcon`. The adaptive vector icon covers every supported device, since `minSdk` is 26.

## Verification

After any change to these files or to the Android launcher resources, run both of these:

```
python -I docs/brand/tools/check_mark.py
```

and the JVM test `LauncherIconResourceTest` (`gradlew testDebugUnitTest`).
