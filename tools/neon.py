"""Puts the neon back on the fin: the film look of render_site.py washes it out. Usage: neon.py FRAMES_DIR (needs numpy and Pillow)."""
import sys
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

import numpy as np
from PIL import Image


def neon(path):
    q = np.asarray(Image.open(path).convert("RGBA"), "f4") / 255
    r, g, b = q[..., 0], q[..., 1], q[..., 2]
    # Nothing else on the aircraft is this green.
    w = np.clip(((g - b) / np.maximum(g, 1e-4) - 0.12) / 0.2, 0, 1) * (g >= r)
    v = np.minimum(g * 1.18, 1)
    out = q.copy()
    for k, c in enumerate((0.8, 1, 0.02)):
        out[..., k] = q[..., k] * (1 - w) + v * c * w
    Image.fromarray((out * 255).round().astype("u1")).save(path)


with ThreadPoolExecutor(8) as pool:
    list(pool.map(neon, Path(sys.argv[1]).glob("*.png")))
