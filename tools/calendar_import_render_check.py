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
            ys, xs = np.nonzero(alpha > 12)
            if len(xs) < 500:
                raise SystemExit(f"FAIL calendar frame {frame}: only {len(xs)} visible pixels")
            bbox = (int(xs.min()), int(ys.min()), int(xs.max()), int(ys.max()))
            if bbox[0] < 0 or bbox[1] < 0 or bbox[2] >= 1080 or bbox[3] >= 1080:
                raise SystemExit(f"FAIL calendar frame {frame}: invalid canvas bounds {bbox}")
            path = f"app/build/calendar-esfand-render/frame-{frame:03d}.png"
            image.save(path)
            print(f"PASS calendar frame {frame}: ink={len(xs)} bbox={bbox}")
    print("PASS real calendar import rendered at six timeline positions (1080x1080)")

if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit("usage: calendar_import_render_check.py <imported-lottie-json>")
    main(sys.argv[1])
