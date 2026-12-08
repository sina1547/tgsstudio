#!/usr/bin/env python3
"""Render the real Alight Motion calendar import through rlottie and verify visible output."""
import gzip
import json
import os
import sys
import tempfile

import numpy as np
from rlottie_python import LottieAnimation

def main(source):
    with open(source, "r", encoding="utf-8") as f:
        root = json.load(f)
    if root.get("w") != 1080 or root.get("h") != 1080:
        raise SystemExit(f"FAIL calendar composition dimensions: {root.get('w')}x{root.get('h')}")

    # A non-empty alpha channel alone is not proof of a successful import: a
    # transparent or black canvas can still satisfy that weak condition. Verify
    # that the imported hierarchy still contains the original editable text
    # objects, including the Persian month and year, before checking rendered ink.
    assets = {
        asset.get("id"): asset
        for asset in root.get("assets", [])
        if isinstance(asset, dict) and asset.get("id")
    }
    live_text = []

    def collect_text(layers, active_assets):
        for layer in layers or []:
            if not isinstance(layer, dict):
                continue
            if layer.get("ty") == 5:
                keys = layer.get("t", {}).get("d", {}).get("k", [])
                for key in keys:
                    style = key.get("s", {}) if isinstance(key, dict) else {}
                    value = style.get("t", "")
                    if value:
                        live_text.append((value, style.get("f", ""), style.get("s", 0)))
            ref_id = layer.get("refId")
            if ref_id and ref_id in assets and ref_id not in active_assets:
                collect_text(assets[ref_id].get("layers", []), active_assets | {ref_id})

    collect_text(root.get("layers", []), set())
    if len(live_text) < 11:
        raise SystemExit(f"FAIL calendar live text preservation: expected 11 text layers, found {len(live_text)}")
    if not any("اسفند" in value for value, _, _ in live_text):
        raise SystemExit("FAIL calendar live text preservation: Persian month text is missing")
    if not any("1403" in value for value, _, _ in live_text):
        raise SystemExit("FAIL calendar live text preservation: year text is missing")
    if any(not font or size <= 0 for _, font, size in live_text):
        raise SystemExit("FAIL calendar live text preservation: a text layer lost its font or size")

    os.makedirs("app/build/calendar-esfand-render", exist_ok=True)
    with tempfile.NamedTemporaryFile(suffix=".tgs") as tgs:
        with gzip.open(tgs.name, "wt", encoding="utf-8") as out:
            json.dump(root, out, ensure_ascii=False, separators=(",", ":"))
        animation = LottieAnimation.from_tgs(tgs.name)
        frames = sorted(set((0, 10, 20, 45, 70, 89)))
        for frame in frames:
            image = animation.render_pillow_frame(frame_num=frame, width=1080, height=1080).convert("RGBA")
            pixels = np.asarray(image)
            alpha = pixels[:, :, 3]
            visible = (alpha > 12) & (np.max(pixels[:, :, :3], axis=2) > 24)
            ys, xs = np.nonzero(visible)
            if len(xs) < 500:
                raise SystemExit(f"FAIL calendar frame {frame}: only {len(xs)} non-black visible pixels")
            if len(np.unique(pixels[visible, :3], axis=0)) < 8:
                raise SystemExit(f"FAIL calendar frame {frame}: rendered artwork has insufficient color variation")
            bbox = (int(xs.min()), int(ys.min()), int(xs.max()), int(ys.max()))
            if bbox[0] < 0 or bbox[1] < 0 or bbox[2] >= 1080 or bbox[3] >= 1080:
                raise SystemExit(f"FAIL calendar frame {frame}: invalid canvas bounds {bbox}")
            path = f"app/build/calendar-esfand-render/frame-{frame:03d}.png"
            image.save(path)
            print(f"PASS calendar frame {frame}: visible_rgb={len(xs)} bbox={bbox}")
    print("PASS real calendar import rendered at six timeline positions (1080x1080)")

if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit("usage: calendar_import_render_check.py <imported-lottie-json>")
    main(sys.argv[1])
