"""Geometry and consistency checker for the Kerala Explorer launcher mark
("Canopy on the Current").

Standard-library Python 3 only. Read-only: it never writes to the repository.

What it checks
  1. The three SVG masters in docs/brand/ carry identical geometry (path data, stroke
     width, round caps and joins) and the expected colours.
  2. The Android resources match the SVG master exactly:
       android/app/src/main/res/drawable/ic_launcher_foreground.xml  (vector)
       android/app/src/main/res/mipmap-anydpi/ic_launcher.xml        (adaptive icon)
     including the 108 x 108 viewport, the colour resources (#FF8C00 / #000000) and the
     monochrome layer reusing the foreground.
  3. Geometry limits on the 108 dp adaptive canvas (centre 54,54):
       - every point of the mark, wave stroke included, inside the 66 dp safe zone
         (radius 33 dp);
       - transparent gap between canopy and wave >= 4 dp;
       - wave band 7 dp.

Usage (from the repository root):
    python -I docs/brand/tools/check_mark.py
    python -I docs/brand/tools/check_mark.py --repo <path-to-repo-root>

Exit status 0 when every check passes, 1 otherwise.
"""
import argparse
import math
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ANDROID_NS = "{http://schemas.android.com/apk/res/android}"
SVG_NS = "{http://www.w3.org/2000/svg}"

ORANGE = "#FF8C00"
BLACK = "#000000"
CANVAS = 108.0
CENTRE = (54.0, 54.0)
SAFE_RADIUS = 33.0
MIN_GAP = 4.0
WAVE_WIDTH = 7.0

# Approved v3 geometry (concept-validation report, owner-approved). Any change to the
# artwork must update these constants deliberately, together with every master and the
# Android vector.
APPROVED_CANOPY = "M28,52 C29.5,45 36,39.5 46,38 C59,36.5 69,39 71.5,45.5 L72.5,52 Q50,49.5 28,52 Z"
APPROVED_WAVE = "M27.5,65.5 C33.5,61 39.5,61 45.5,64 C51.5,67 59,68.5 67,65.5 C74,63 79,57.5 83,51"

SVG_FILES = {
    "kerala-explorer-mark.svg": {"colour": ORANGE, "background": None},
    "kerala-explorer-icon.svg": {"colour": ORANGE, "background": BLACK},
    "kerala-explorer-mark-monochrome.svg": {"colour": "#FFFFFF", "background": None},
}


# --- Path parsing and sampling ---------------------------------------------------------

_TOKEN = re.compile(r"[MmLlCcQqZz]|-?\d*\.?\d+(?:[eE][-+]?\d+)?")
_ARGS = {"M": 2, "L": 2, "C": 6, "Q": 4, "Z": 0}


def parse_path(d):
    """Parse absolute M/L/C/Q/Z path data into segments [(kind, p0, p1, ...)].

    Relative commands are rejected on purpose: the masters use absolute coordinates only.
    """
    tokens = _TOKEN.findall(d)
    segs, i, cur, start, cmd = [], 0, None, None, None
    while i < len(tokens):
        t = tokens[i]
        if t.isalpha():
            if t.islower():
                raise ValueError(f"relative path command '{t}' not supported")
            cmd = t
            i += 1
            if cmd == "Z":
                if cur != start:
                    segs.append(("L", cur, start))
                cur = start
                continue
        n = _ARGS[cmd]
        nums = [float(x) for x in tokens[i:i + n]]
        if len(nums) != n:
            raise ValueError(f"truncated '{cmd}' in path data")
        i += n
        pts = [(nums[k], nums[k + 1]) for k in range(0, n, 2)]
        if cmd == "M":
            cur = start = pts[0]
            cmd = "L"  # implicit lineto after moveto
        else:
            segs.append((cmd, cur, *pts))
            cur = pts[-1]
    return segs


def normalise(d):
    """Canonical numeric form of path data, for exact comparisons."""
    out = []
    for t in _TOKEN.findall(d):
        out.append(t if t.isalpha() else f"{float(t):g}")
    return " ".join(out)


def sample(segs, n=400):
    pts = []
    for s in segs:
        kind = s[0]
        for i in range(n + 1):
            t = i / n
            if kind == "L":
                (x0, y0), (x1, y1) = s[1], s[2]
                pts.append((x0 + (x1 - x0) * t, y0 + (y1 - y0) * t))
            elif kind == "Q":
                p0, p1, p2 = s[1], s[2], s[3]
                a, b, c = (1 - t) ** 2, 2 * (1 - t) * t, t * t
                pts.append((a * p0[0] + b * p1[0] + c * p2[0], a * p0[1] + b * p1[1] + c * p2[1]))
            else:
                p0, p1, p2, p3 = s[1], s[2], s[3], s[4]
                a, b, c, d = (1 - t) ** 3, 3 * (1 - t) ** 2 * t, 3 * (1 - t) * t * t, t ** 3
                pts.append((a * p0[0] + b * p1[0] + c * p2[0] + d * p3[0],
                            a * p0[1] + b * p1[1] + c * p2[1] + d * p3[1]))
    return pts


def geometry(canopy_d, wave_d, wave_w):
    can = sample(parse_path(canopy_d))
    wav = sample(parse_path(wave_d))
    dist = lambda p, q: math.hypot(p[0] - q[0], p[1] - q[1])
    half = wave_w / 2
    xs = [p[0] for p in can] + [p[0] + s for p in wav for s in (-half, half)]
    ys = [p[1] for p in can] + [p[1] + s for p in wav for s in (-half, half)]
    return {
        "farthest canopy point from centre (dp)": max(dist(p, CENTRE) for p in can),
        "farthest wave edge from centre (dp)": max(dist(p, CENTRE) for p in wav) + half,
        "transparent gap canopy-wave (dp)": min(dist(p, q) for p in can for q in wav) - half,
        "mark width (dp)": max(xs) - min(xs),
        "mark height (dp)": max(ys) - min(ys),
    }


# --- Readers ---------------------------------------------------------------------------

def read_svg(path):
    root = ET.parse(path).getroot()
    paths = {p.get("id"): p for p in root.iter(SVG_NS + "path")}
    rects = [r for r in root.iter(SVG_NS + "rect")]
    return root, paths, rects


def read_colours(res_dir):
    colours = {}
    for f in (res_dir / "values").glob("*.xml"):
        for c in ET.parse(f).getroot().iter("color"):
            colours[c.get("name")] = (c.text or "").strip()
    return colours


def resolve(value, colours, depth=0):
    if value and value.startswith("@color/") and depth < 10:
        return resolve(colours.get(value[len("@color/"):]), colours, depth + 1)
    return value


# --- Checks ----------------------------------------------------------------------------

class Report:
    def __init__(self):
        self.failures = 0

    def check(self, ok, label, detail=""):
        print(f"  [{'PASS' if ok else 'FAIL'}] {label}" + (f": {detail}" if detail else ""))
        if not ok:
            self.failures += 1


def check_svgs(brand, r):
    print("SVG masters (docs/brand)")
    for name, spec in SVG_FILES.items():
        f = brand / name
        if not f.is_file():
            r.check(False, f"{name} exists")
            continue
        root, paths, rects = read_svg(f)
        r.check(root.get("viewBox") == "0 0 108 108", f"{name} viewBox 0 0 108 108", root.get("viewBox"))
        can, wav = paths.get("canopy"), paths.get("current")
        r.check(can is not None and normalise(can.get("d")) == normalise(APPROVED_CANOPY),
                f"{name} canopy path = approved v3")
        r.check(wav is not None and normalise(wav.get("d")) == normalise(APPROVED_WAVE),
                f"{name} wave path = approved v3")
        if can is None or wav is None:
            continue
        r.check(can.get("fill", "").upper() == spec["colour"], f"{name} canopy fill {spec['colour']}", can.get("fill"))
        r.check(wav.get("fill") == "none" and wav.get("stroke", "").upper() == spec["colour"],
                f"{name} wave is an unfilled {spec['colour']} stroke")
        r.check(float(wav.get("stroke-width", "0")) == WAVE_WIDTH, f"{name} wave stroke width {WAVE_WIDTH:g}",
                wav.get("stroke-width"))
        r.check(wav.get("stroke-linecap") == "round" and wav.get("stroke-linejoin") == "round",
                f"{name} wave round caps and joins")
        if spec["background"]:
            ok = any(x.get("fill", "").upper() == spec["background"] and x.get("width") == "108"
                     and x.get("height") == "108" for x in rects)
            r.check(ok, f"{name} full-canvas background {spec['background']}")
        else:
            r.check(not rects, f"{name} has no background (transparent)")


def check_android(repo, r):
    print("Android resources")
    res = repo / "android" / "app" / "src" / "main" / "res"
    colours = read_colours(res)
    vec_file = res / "drawable" / "ic_launcher_foreground.xml"
    ada_file = res / "mipmap-anydpi" / "ic_launcher.xml"
    if not vec_file.is_file() or not ada_file.is_file():
        r.check(False, "launcher resources exist", f"{vec_file.is_file()=}, {ada_file.is_file()=}")
        return
    v = ET.parse(vec_file).getroot()
    a = lambda el, k: el.get(ANDROID_NS + k)
    r.check(v.tag == "vector", "foreground is a <vector>")
    r.check((a(v, "width"), a(v, "height")) == ("108dp", "108dp"), "vector size 108dp x 108dp")
    r.check((a(v, "viewportWidth"), a(v, "viewportHeight")) == ("108", "108"), "vector viewport 108 x 108")
    vpaths = list(v.iter("path"))
    r.check(len(vpaths) == 2, "vector has exactly 2 paths", str(len(vpaths)))
    if len(vpaths) == 2:
        can, wav = vpaths
        r.check(normalise(a(can, "pathData")) == normalise(APPROVED_CANOPY), "vector canopy pathData = SVG master")
        r.check(normalise(a(wav, "pathData")) == normalise(APPROVED_WAVE), "vector wave pathData = SVG master")
        r.check((resolve(a(can, "fillColor"), colours) or "").upper() == ORANGE, "canopy fill resolves to #FF8C00",
                a(can, "fillColor"))
        r.check(a(can, "strokeWidth") in (None, "0"), "canopy has no stroke")
        r.check((resolve(a(wav, "strokeColor"), colours) or "").upper() == ORANGE, "wave stroke resolves to #FF8C00",
                a(wav, "strokeColor"))
        r.check(float(a(wav, "strokeWidth") or 0) == WAVE_WIDTH, f"wave strokeWidth {WAVE_WIDTH:g}", a(wav, "strokeWidth"))
        r.check(a(wav, "strokeLineCap") == "round" and a(wav, "strokeLineJoin") == "round", "wave round caps and joins")
        fill = (a(wav, "fillColor") or "#00000000").upper()
        r.check(fill in ("#00000000", "@ANDROID:COLOR/TRANSPARENT"), "wave fill transparent", fill)

    ad = ET.parse(ada_file).getroot()
    layer = lambda n: ad.find(n).get(ANDROID_NS + "drawable") if ad.find(n) is not None else None
    r.check(ad.tag == "adaptive-icon", "mipmap-anydpi/ic_launcher.xml is an <adaptive-icon>")
    r.check((resolve(layer("background"), colours) or "").upper() == BLACK, "background layer resolves to #000000",
            layer("background"))
    r.check(layer("foreground") == "@drawable/ic_launcher_foreground", "foreground layer", layer("foreground"))
    r.check(layer("monochrome") == "@drawable/ic_launcher_foreground", "monochrome layer reuses foreground",
            layer("monochrome"))

    man = ET.parse(repo / "android" / "app" / "src" / "main" / "AndroidManifest.xml").getroot()
    app = man.find("application")
    r.check(app.get(ANDROID_NS + "icon") == "@mipmap/ic_launcher", "manifest android:icon = @mipmap/ic_launcher")
    r.check(app.get(ANDROID_NS + "roundIcon") is None, "manifest has no roundIcon")
    pngs = [p for p in res.glob("mipmap-*/*") if p.suffix.lower() in (".png", ".webp")]
    r.check(not pngs, "no density-specific launcher bitmaps", ", ".join(str(p) for p in pngs))


def check_geometry(r):
    print("Geometry (108 dp canvas, centre 54,54)")
    g = geometry(APPROVED_CANOPY, APPROVED_WAVE, WAVE_WIDTH)
    r.check(g["farthest canopy point from centre (dp)"] <= SAFE_RADIUS, "canopy inside 66 dp safe zone",
            f"{g['farthest canopy point from centre (dp)']:.2f} <= {SAFE_RADIUS:g}")
    r.check(g["farthest wave edge from centre (dp)"] <= SAFE_RADIUS, "wave (stroke edge) inside 66 dp safe zone",
            f"{g['farthest wave edge from centre (dp)']:.2f} <= {SAFE_RADIUS:g}")
    r.check(g["transparent gap canopy-wave (dp)"] >= MIN_GAP, "transparent gap canopy-wave",
            f"{g['transparent gap canopy-wave (dp)']:.2f} >= {MIN_GAP:g}")
    print(f"  [INFO] mark size {g['mark width (dp)']:.1f} x {g['mark height (dp)']:.1f} dp")


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n", 1)[0])
    ap.add_argument("--repo", default=str(Path(__file__).resolve().parents[3]),
                    help="repository root (default: inferred from this file's location)")
    args = ap.parse_args()
    repo = Path(args.repo).resolve()
    r = Report()
    check_svgs(repo / "docs" / "brand", r)
    check_android(repo, r)
    check_geometry(r)
    print("RESULT:", "PASS" if r.failures == 0 else f"FAIL ({r.failures} check(s) failed)")
    return 0 if r.failures == 0 else 1


if __name__ == "__main__":
    sys.exit(main())
