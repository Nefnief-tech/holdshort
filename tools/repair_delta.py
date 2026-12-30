"""Delta's A220 paint is dirty and its 757 paint is a retro design. This rebuilds both from paint of the same source.

python3 -I tools/repair_delta.py PAINT_DIR OUTPUT_DIR
PAINT_DIR holds a220_DAL.jpg, b757_UAL.jpg and the plain paints a220_plain.jpg and a221_plain.jpg (see render_aircraft.py).
"""
import sys
import numpy as np
from PIL import Image, ImageDraw, ImageFilter

src, out = sys.argv[1:3]
NAVY = (4, 30, 58)
load = lambda n, mode='RGB': Image.open(f'{src}/{n}.jpg').convert(mode).resize((2048, 2048), Image.LANCZOS)
dal = load('a220_DAL'); px = np.asarray(dal).astype(int)
colored = Image.fromarray(((px.max(2) - px.min(2) > 24) * 255).astype('uint8')).filter(ImageFilter.MedianFilter(3))

def element(box):
    """A logo or title with the background made transparent."""
    e = dal.crop(box).convert('RGBA'); e.putalpha(colored.crop(box)); return e

# The symbol on the fin, traced from b767_DAL.jpg at 1100 x 1100, and three corners of that fin.
RED, DARK = (200, 16, 46), (134, 24, 38)
SYMBOL = (
    (RED, ((0, 388), (253, 388), (335, 483), (217, 498), (44, 388))), (DARK, ((217, 498), (335, 483), (247, 705), (243, 705))),
    (RED, ((0, 401), (183, 518), (120, 575), (60, 600))), (DARK, ((60, 600), (120, 575), (183, 518), (213, 705), (120, 705))),
)
CORNERS = ((20, 288), (183, 705), (165, 285))

def symbol(img, mask, corners, mirror=None):
    """Draws it on the fin with these corners: top and bottom of the back edge, top of the front edge."""
    m = np.array([[x, y, 1] for x, y in CORNERS], float); fit = np.linalg.solve(m, np.array(corners, float))
    big = Image.new('RGB', (img.width * 2, img.height * 2), NAVY); draw = ImageDraw.Draw(big)
    for color, points in SYMBOL:
        at = [np.array([x, y, 1]) @ fit for x, y in points]
        if mirror: at = [(mirror[0] - x, y + mirror[1]) for x, y in at]
        draw.polygon([(x * u * 2, y * u * 2) for x, y in at], fill=color)
    img.paste(big.resize(img.size, Image.LANCZOS), (0, 0), mask)

def fuselage_belly(img, plain, rows):
    """Everything below a straight line on the two fuselage sides."""
    d = np.asarray(img).copy(); outside = np.asarray(plain) > 250
    for top, bottom in rows:
        part = d[top:bottom]; part[~outside[top:bottom]] = NAVY
    return Image.fromarray(d)

u = 2048 / 1000
title_a, title_b = (element([int(v * u) for v in b]) for b in ((180, 14, 276, 34), (731, 146, 826, 164)))
for model, titles, belly in (
    ('a220', ((180, 14), (731, 146)), ((84, 116), (214, 246))),
    ('a221', ((180, 14), (731, 142)), ((92, 125), (221, 256))),
):
    plain = load(f'{model}_plain', 'L')
    # White with only a hint of the baked shadows, which are far too strong.
    base = Image.fromarray(np.clip(np.asarray(plain).astype(float) * .12 + 222, 0, 255).astype('uint8')).convert('RGB')
    img = fuselage_belly(base, plain, [[int(v * u) for v in r] for r in belly])
    d = np.asarray(img).copy(); inside = np.asarray(plain) < 250
    # Both fins, cut off where the wings lie next to them.
    fin = ((30, 570), (128, 578), (158, 592), (352, 838), (495, 930), (495, 965), (120, 965))
    shapes = Image.new('L', plain.size); draw = ImageDraw.Draw(shapes)
    for side in (fin, [(1014 - x, y) for x, y in fin]): draw.polygon([(x * u, y * u) for x, y in side], fill=128)
    # The winglets and the fairing under the wing.
    parts = ((560, 355, 945, 548), (0, 269, 1000, 354)) if model == 'a220' else ((588, 395, 868, 512), (0, 302, 1000, 402))
    fill = (np.asarray(shapes) == 128) & inside
    for box in parts:
        l, t, r, b = (int(v * u) for v in box); area = np.zeros_like(fill); area[t:b, l:r] = inside[t:b, l:r]; fill |= area
    # The right wing reaches into the box of the winglets.
    y, x = np.mgrid[:2048, :2048] / u; line = 575 if model == 'a220' else 555
    fill &= ~((y > line - .4 * (x - 685)) & (x > 685) & (y < 600) & (y > 402))
    d[fill] = NAVY; img = Image.fromarray(d); half = np.arange(2048) < 1024
    for mirror, side in ((None, half), ((1014, 0), ~half)):
        symbol(img, Image.fromarray(((np.asarray(shapes) == 128) & inside & side).astype('uint8') * 255), ((42, 592), (132, 925), (150, 592)), mirror)
    for e, (x, y) in zip((title_a, title_b), titles): img.paste(e, (int(x * u), int(y * u)), e)
    img.save(f'{out}/{model}_DAL.jpg', quality=95)

img = load('b757_UAL'); d = np.asarray(img).copy(); p = d.astype(int)
def rect(l, t, r, b): return slice(int(t * u), int(b * u)), slice(int(l * u), int(r * u))
for box in ((125, 155, 260, 180), (740, 202, 780, 212), (740, 845, 875, 868), (220, 891, 262, 902)): # titles, registrations
    s = rect(*box); d[s] = d[s[0], s[1].start - 6:s[1].start - 5]
for box in ((0, 199.5, 956, 243), (44, 889, 1000, 932)): # belly: the grey and its gold line
    s = rect(*box); q = p[s]; d[s][q.min(2) < 236] = NAVY
fins = []
for box in ((805, 0, 1000, 166), (0, 675, 195, 856)):
    s = rect(*box); m = Image.fromarray(((p[s].min(2) < 200) * 255).astype('uint8'))
    m = m.filter(ImageFilter.MaxFilter(13)).filter(ImageFilter.MinFilter(13)); f = np.zeros((2048, 2048), 'uint8'); f[s] = m; fins.append(Image.fromarray(f))
s = rect(140, 625, 605, 795); d[s][np.abs(p[s] - 178).max(2) < 12] = NAVY # engines
for box in ((450, 20, 540, 128), (720, 20, 812, 128)): # winglets
    s = rect(*box); q = p[s]; d[s][q.max(2) - q.min(2) > 40] = NAVY
img = Image.fromarray(d)
for f, mirror in zip(fins, ((1002, -688), None)): symbol(img, f, ((-5, 684), (52, 853), (45, 684)), mirror)
def put(e, x, y, w):
    e = e.resize((int(w * u), int(w * u * e.height / e.width)), Image.LANCZOS); img.paste(e, (int(x * u), int(y * u)), e)
put(title_a, 135, 158, 125); put(title_b, 735, 845, 125)
img.save(f'{out}/b757_DAL.jpg', quality=95)
