#!/usr/bin/env python3
"""Draws the README badges as monochrome arrow-shaped SVGs in assets/badges/.

Usage: badges.py OWNER/REPO ANDROID_PACKAGE LICENSE [--release vX] [--fdroid vX]

Without --release/--fdroid the versions are read from the GitHub and F-Droid APIs.
If a lookup fails, the badge that is already in the repository is kept.
"""
import json
import os
import sys
import urllib.request
from xml.sax.saxutils import escape

OUT_DIR = "assets/badges"

HEIGHT = 22
TIP = 8           # length of the arrow point
NOTCH = 5         # depth of the notch in the arrow tail
PAD = 8
FONT_SIZE = 11
CHAR = 6.6        # monospace advance at 11px; textLength pins the exact width
LABEL_BG = "#0a0a0b"
LABEL_FG = "#9c9ca3"
VALUE_BG = "#2a2a2e"
VALUE_FG = "#f4f4f5"
FONT = "ui-monospace,SFMono-Regular,Menlo,Consolas,'DejaVu Sans Mono',monospace"


def badge(label: str, value: str) -> str:
    lw = round(PAD + NOTCH + len(label) * CHAR + PAD)   # label body, without its point
    vw = round(TIP + PAD + len(value) * CHAR + PAD)     # value body, starts under the label point
    width = lw + vw + TIP
    mid = HEIGHT / 2
    # The value is an arrow that runs under the label's point; the label is the arrow's tail.
    value_shape = f"M{lw} 0H{lw + vw}L{lw + vw + TIP} {mid}L{lw + vw} {HEIGHT}H{lw}Z"
    label_shape = f"M0 0H{lw}L{lw + TIP} {mid}L{lw} {HEIGHT}H0L{NOTCH} {mid}Z"
    label_x = NOTCH + PAD
    value_x = lw + TIP + PAD
    baseline = mid + FONT_SIZE * 0.36
    title = escape(f"{label}: {value}")
    return f"""<svg xmlns="http://www.w3.org/2000/svg" width="{width}" height="{HEIGHT}" viewBox="0 0 {width} {HEIGHT}" role="img" aria-label="{title}">
  <title>{title}</title>
  <path d="{value_shape}" fill="{VALUE_BG}"/>
  <path d="{label_shape}" fill="{LABEL_BG}"/>
  <g font-family="{FONT}" font-size="{FONT_SIZE}" letter-spacing="0">
    <text x="{label_x}" y="{baseline:.1f}" fill="{LABEL_FG}" textLength="{len(label) * CHAR:.1f}" lengthAdjust="spacingAndGlyphs">{escape(label)}</text>
    <text x="{value_x}" y="{baseline:.1f}" fill="{VALUE_FG}" textLength="{len(value) * CHAR:.1f}" lengthAdjust="spacingAndGlyphs">{escape(value)}</text>
  </g>
</svg>
"""


def fetch_json(url: str, token: str | None = None):
    request = urllib.request.Request(url, headers={"User-Agent": "badges", "Accept": "application/json"})
    if token:
        request.add_header("Authorization", f"Bearer {token}")
    with urllib.request.urlopen(request, timeout=20) as response:
        return json.load(response)


def latest_release(repo: str) -> str | None:
    try:
        data = fetch_json(f"https://api.github.com/repos/{repo}/releases/latest", os.environ.get("GITHUB_TOKEN"))
        return data.get("tag_name")
    except Exception as error:  # keep the existing badge
        print(f"release lookup failed: {error}", file=sys.stderr)
        return None


def fdroid_version(package: str) -> str | None:
    try:
        data = fetch_json(f"https://f-droid.org/api/v1/packages/{package}")
        name = data.get("suggestedVersionName") or next(
            (p["versionName"] for p in data.get("packages", []) if p.get("versionCode") == data.get("suggestedVersionCode")),
            None,
        )
        return name if not name or name.startswith("v") else f"v{name}"
    except Exception as error:  # keep the existing badge
        print(f"F-Droid lookup failed: {error}", file=sys.stderr)
        return None


def write(name: str, label: str, value: str | None) -> None:
    if not value:
        return
    os.makedirs(OUT_DIR, exist_ok=True)
    with open(os.path.join(OUT_DIR, f"{name}.svg"), "w", encoding="utf-8") as file:
        file.write(badge(label, value))


def main() -> None:
    args = sys.argv[1:]
    options = {}
    while len(args) > 3 and args[-2].startswith("--"):
        options[args[-2][2:]] = args[-1]
        args = args[:-2]
    repo, package, license_name = args
    write("release", "release", options.get("release") or latest_release(repo))
    write("fdroid", "f-droid", options.get("fdroid") or fdroid_version(package))
    write("license", "license", license_name)


if __name__ == "__main__":
    main()
