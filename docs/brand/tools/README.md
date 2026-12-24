# Brand tools

## `check_mark.py`: launcher mark geometry and consistency checker

A read-only check, written in standard-library Python 3 with no dependencies. It confirms that the launcher mark is identical everywhere it appears and still meets the adaptive-icon geometry limits.

### Running it

From the repository root:

```
python -I docs/brand/tools/check_mark.py
```

If you run it from anywhere else, pass the repository root:

```
python -I docs/brand/tools/check_mark.py --repo <path-to-repository-root>
```

The exit status is `0` when every check passes and `1` when any check fails. Each check prints `[PASS]` or `[FAIL]`, followed by a final `RESULT:` line.

### What it checks

1. **SVG masters** (`docs/brand/*.svg`):
   - every master has the `0 0 108 108` viewBox;
   - every master uses the approved canopy and wave path data;
   - the wave is an unfilled stroke, 7 units wide, with round caps and joins;
   - the colours are right: `#FF8C00` for the mark and icon, and `#FFFFFF` as the monochrome placeholder;
   - only the icon master has the `#000000` background, and the mark masters are transparent.
2. **Android resources**:
   - `res/drawable/ic_launcher_foreground.xml` is a 108dp vector with a 108 × 108 viewport, and its two paths are equal to the SVG master. The comparison is numeric, so `7` equals `7.0`.
   - The colour references resolve through `res/values/*.xml` to `#FF8C00`.
   - The wave fill is transparent.
   - `res/mipmap-anydpi/ic_launcher.xml` has a background that resolves to `#000000`. Its foreground and monochrome layers are both `@drawable/ic_launcher_foreground`.
   - The manifest has `android:icon="@mipmap/ic_launcher"` and no `roundIcon`.
   - There are no density-specific launcher PNG or WebP files.
3. **Geometry** on the 108 dp canvas, with its centre at (54, 54):
   - every point of the canopy, and every point of the wave including half the stroke width, lies within the 66 dp safe zone (a radius of 33 dp);
   - the transparent gap between the canopy and the wave is at least 4 dp.

The current results are:

| Measurement | Value | Limit |
|---|---|---|
| Canopy, farthest point from the centre | 26.08 dp | 33 dp or less |
| Wave edge, farthest point from the centre | 32.65 dp | 33 dp or less |
| Gap between canopy and wave | 4.47 dp | 4 dp or more |
| Mark size | 62.5 × 33.1 dp | n/a |

### Changing the artwork

The approved path data is held as constants (`APPROVED_CANOPY` and `APPROVED_WAVE`) in `check_mark.py`. These constants are what make the checker fail on an accidental edit. A deliberate redesign needs owner approval, and must update the following together:

- the three SVG masters;
- `ic_launcher_foreground.xml`;
- the constants in this script;
- the expected values in the JVM test `android/app/src/test/java/com/keralaexplorer/app/ui/LauncherIconResourceTest.java`.

Then run this checker and the unit tests.

The path parser accepts only absolute `M`, `L`, `C`, `Q` and `Z` commands, which is how the masters are written. If an editor re-exports the masters with relative commands or arcs, the checker fails on purpose.
