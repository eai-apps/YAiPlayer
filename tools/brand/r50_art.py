"""Демо-картинки для пустых мест на тестовых снимках тем (пост 5.0): видео — нарисованный пейзаж,
логотипы — выдуманные значки. Интерфейс на снимках не меняется."""
import math
import random

import numpy as np
from PIL import Image, ImageDraw, ImageFilter
from scipy import ndimage

SKIES = [((24, 20, 72), (255, 122, 89)), ((8, 40, 74), (94, 234, 212)), ((46, 16, 80), (255, 184, 108))]


def landscape(w, h, variant=0, seed=7):
    rnd = random.Random(seed + variant)
    top, low = SKIES[variant % len(SKIES)]
    t = np.linspace(0, 1, h)[:, None, None] ** 1.3
    sky = np.array(top)[None, None, :] * (1 - t) + np.array(low)[None, None, :] * t
    im = Image.fromarray(np.repeat(sky, w, axis=1).astype("uint8"), "RGB").convert("RGBA")
    glow = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    cx, cy, r = int(w * 0.68), int(h * 0.55), int(h * 0.16)
    ImageDraw.Draw(glow).ellipse([cx - r * 2, cy - r * 2, cx + r * 2, cy + r * 2], fill=low + (130,))
    im.alpha_composite(glow.filter(ImageFilter.GaussianBlur(r)))
    d = ImageDraw.Draw(im)
    d.ellipse([cx - r, cy - r, cx + r, cy + r], fill=(255, 236, 196, 255))
    for _ in range(70):
        x, y = rnd.randrange(w), rnd.randrange(int(h * 0.4))
        d.ellipse([x, y, x + 2, y + 2], fill=(255, 255, 255, rnd.randrange(60, 200)))
    for layer, (base, amp) in enumerate(((0.66, 0.17), (0.76, 0.13), (0.88, 0.09))):
        k = 1 - (layer + 1) * 0.25
        col = tuple(int(top[i] * k + low[i] * 0.12 * (2 - layer)) for i in range(3))
        pts = [(0, h)]
        phase = rnd.random() * 6
        for x in range(0, w + 8, 8):
            u = x / w
            y = base - amp * abs(math.sin(u * (3 + layer) + phase)) - 0.025 * math.sin(u * 23 + layer * 2)
            pts.append((x, int(y * h)))
        pts.append((w, h))
        d.polygon(pts, fill=col + (255,))
    return im.convert("RGB")


GRADS = [((255, 94, 98), (255, 153, 102)), ((142, 68, 232), (236, 72, 153)), ((14, 165, 233), (45, 212, 191)),
         ((245, 158, 11), (251, 90, 60)), ((79, 70, 229), (59, 130, 246)), ((16, 185, 129), (132, 204, 22))]


def icon(w, h, n):
    a, b = GRADS[n % len(GRADS)]
    t = np.linspace(0, 1, w)[None, :, None]
    im = Image.fromarray(np.repeat(np.array(a) * (1 - t) + np.array(b) * t, h, axis=0).astype("uint8"), "RGB")
    d = ImageDraw.Draw(im)
    cx, cy, r = w / 2, h / 2, min(w, h) * 0.3
    k = n % 4
    if k == 0:
        d.polygon([(cx - r * .7, cy - r), (cx + r, cy), (cx - r * .7, cy + r)], fill="white")
    elif k == 1:
        d.polygon([(cx + (r if i % 2 == 0 else r * .45) * math.sin(i * math.pi / 5),
                    cy - (r if i % 2 == 0 else r * .45) * math.cos(i * math.pi / 5)) for i in range(10)], fill="white")
    elif k == 2:
        d.ellipse([cx - r, cy - r, cx + r, cy + r], fill="white")
        for i in range(5):
            x, y = cx + r * .55 * math.cos(i * 1.2566), cy + r * .55 * math.sin(i * 1.2566)
            d.ellipse([x - r * .2, y - r * .2, x + r * .2, y + r * .2], fill=b)
    else:
        d.rounded_rectangle([cx - r * 1.2, cy - r * .5, cx + r * 1.2, cy + r * .8], radius=r * .15, fill="white")
        d.polygon([(cx - r * 1.2, cy - r * .65), (cx + r * 1.1, cy - r * 1.15), (cx + r * 1.2, cy - r * .8)], fill="white")
    return im


def _mask(im, color, tol):
    a = np.asarray(im.convert("RGB")).astype(int)
    return (np.abs(a - np.array(color)).max(axis=2) <= tol)


def fill(im, color, art, tol=6, box=None, min_size=40):
    """Every solid block of `color` (optionally only inside `box`) gets art(w, h, index)."""
    im = im.convert("RGB")
    m = _mask(im, color, tol)
    if box:
        keep = np.zeros_like(m)
        keep[box[1]:box[3], box[0]:box[2]] = True
        m &= keep
    lab, _ = ndimage.label(m)
    n = 0
    for i, sl in enumerate(ndimage.find_objects(lab), 1):
        ys, xs = sl
        w, h = xs.stop - xs.start, ys.stop - ys.start
        if w < min_size or h < min_size:
            continue
        shape = ndimage.binary_fill_holes(lab[sl] == i)
        im.paste(art(w, h, n), (xs.start, ys.start), Image.fromarray((shape * 255).astype("uint8")))
        n += 1
    return im


def fog(im, variant=1):
    """Screen-blend a blurred landscape under the list, as the fog mode shows the playing channel."""
    from PIL import ImageChops
    bg = landscape(im.width, im.height, variant).filter(ImageFilter.GaussianBlur(9)).point(lambda v: int(v * 0.62))
    return ImageChops.screen(im.convert("RGB").point(lambda v: int(v * 0.92)), bg)
