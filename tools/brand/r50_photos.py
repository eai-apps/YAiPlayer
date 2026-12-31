#!/usr/bin/env python3
"""Фото телевизора от владельца (31.12 17:07) → ровные снимки экрана для слайдов.
python3 -I r50_photos.py ПАПКА_С_ФОТО ПАПКА_РЕЗУЛЬТАТА"""
import os
import sys

import numpy as np
from PIL import Image, ImageDraw, ImageEnhance, ImageFilter

# имя: (файл, углы экрана TL TR BR BL на фото, размер результата)
SHOTS = {
    "vizo-home": ("e31cac0a", [(18, 48), (2578, 66), (2462, 1432), (138, 1380)], (1920, 1080)),
    "vizo-grid": ("324672e6", [(24, 88), (2508, 70), (2388, 1394), (158, 1388)], (1920, 1080)),
    "vizo-play": ("755e1e4d", [(64, 182), (2480, 194), (2400, 1450), (118, 1450)], (1920, 1020)),
    "themes": ("096879c2", [(52, 30), (2502, 68), (2422, 1420), (122, 1356)], (1920, 1080)),
    "mate-guide": ("b74fdab0", [(64, 106), (2576, 82), (2576, 1450), (178, 1450)], (1920, 1040)),
    "mate-list": ("dd743078", [(18, 90), (2526, 142), (2440, 1430), (112, 1426)], (1920, 1040)),
    "mate-menu": ("0b14c0e9", [(0, 56), (2540, 72), (2440, 1398), (106, 1412)], (1920, 1040)),
    "radio-home": ("198ddccc", [(60, 62), (2404, 48), (2302, 1292), (164, 1294)], (1920, 1080)),
    "radio-play": ("47194f88", [(86, 86), (2356, 124), (2250, 1332), (166, 1305)], (1920, 1080)),
}


def warp(im, quad, size):
    w, h = size
    a, b = [], []
    for (x, y), (u, v) in zip([(0, 0), (w, 0), (w, h), (0, h)], quad):
        a.append([x, y, 1, 0, 0, 0, -u * x, -u * y])
        a.append([0, 0, 0, x, y, 1, -v * x, -v * y])
        b += [u, v]
    k = np.linalg.solve(np.array(a, float), np.array(b, float))
    return im.transform(size, Image.PERSPECTIVE, k.tolist(), Image.BICUBIC)


def enhance(im):
    im = im.filter(ImageFilter.GaussianBlur(0.6))  # муар от пикселей телевизора
    im = im.filter(ImageFilter.UnsharpMask(radius=1.6, percent=90, threshold=2))
    im = ImageEnhance.Contrast(im).enhance(1.08)
    return ImageEnhance.Color(im).enhance(1.06)


# Размываем: кадры фильмов в окне видео и одну откровенную обложку радиостанции.
BLUR = {
    "vizo-play": [(0, 0, 1087, 612)],
    "mate-guide": [(1232, 20, 1920, 416)],
    "mate-list": [(1232, 22, 1915, 405)],
    "mate-menu": [(1698, 22, 1915, 406)],
    "radio-home": [(1040, 548, 1172, 678)],
}
# Стираем строки, которым не место в посте: «Beta 6.82» и название плейлиста.
ERASE = {"mate-menu": [(94, 74, 222, 101), (0, 124, 150, 188)]}


def blur(im, box):
    part = im.crop(box).filter(ImageFilter.GaussianBlur(13))
    mask = Image.new("L", part.size, 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, part.width - 1, part.height - 1], radius=18, fill=255)
    im.paste(part, box[:2], mask)


def erase(im, box):
    """Замазывает прямоугольник плавным переходом между строками над и под ним."""
    x0, y0, x1, y1 = box
    a = np.asarray(im).astype(float).copy()
    top, bot = a[y0 - 4:y0, x0:x1].mean(axis=0), a[y1:y1 + 4, x0:x1].mean(axis=0)
    t = np.linspace(0, 1, y1 - y0)[:, None, None]
    a[y0:y1, x0:x1] = top[None] * (1 - t) + bot[None] * t
    return Image.fromarray(a.astype("uint8"))


def main(src, out):
    os.makedirs(out, exist_ok=True)
    for name, (stem, quad, size) in SHOTS.items():
        im = Image.open(os.path.join(src, stem + "-image.jpg")).convert("RGB")
        res = enhance(warp(im, quad, size))
        for box in ERASE.get(name, []):
            res = erase(res, box)
        for box in BLUR.get(name, []):
            blur(res, box)
        res.save(os.path.join(out, "ph-" + name + ".jpg"), quality=92, optimize=True)


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
