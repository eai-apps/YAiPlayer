#!/usr/bin/env python3
"""Постер поста «Плейлист по QR-коду» -> docs/posts/qr/slide-01.jpg (1280x720).
Запуск из корня репозитория: python3 tools/brand/make_qr_post.py   (нужен: pip install segno)"""
import io, os
import segno
from PIL import Image, ImageDraw, ImageFont

ROOT = os.path.join(os.path.dirname(__file__), "..", "..")
OUT = os.path.join(ROOT, "docs", "posts", "qr", "slide-01.jpg")
W, H = 1280, 720
B = "/usr/share/fonts/opentype/inter/Inter-Bold.otf"
R = "/usr/share/fonts/opentype/inter/Inter-Regular.otf"
M = "/usr/share/fonts/opentype/inter/Inter-Medium.otf"
f = lambda p, s: ImageFont.truetype(p, s)
BOT = "https://t.me/YAiPlayer_App_bot?start=dl"

bg = Image.new("RGB", (W, H)); px = bg.load()
for y in range(H):
    t = y / H
    for x in range(W):
        px[x, y] = (int(4 + 8 * t), int(14 + 12 * t), int(11 + 14 * t))
d = ImageDraw.Draw(bg, "RGBA")
for r, a in ((460, 20), (320, 26), (190, 34)):
    d.ellipse((W - r - 120, 120 - r // 2, W + r - 120, 120 + r * 3 // 2 - r // 2), fill=(82, 219, 200, a))

logo = Image.open(os.path.join(ROOT, "brand", "logo-512-square.png")).convert("RGBA").resize((96, 96))
m = Image.new("L", (96, 96), 0); ImageDraw.Draw(m).rounded_rectangle((0, 0, 95, 95), radius=24, fill=255)
bg.paste(logo, (80, 64), m)
d.text((196, 80), "YAiPlayer", font=f(B, 40), fill="white")

d.text((80, 216), "Плейлист в телевизор", font=f(B, 54), fill="white")
d.text((80, 282), "за 2 секунды", font=f(B, 54), fill=(82, 219, 200))
d.text((80, 396), "Наведите камеру телефона на QR-код.", font=f(M, 30), fill=(206, 220, 216))
d.text((80, 440), "Ссылка на плейлист, портал или сам файл —", font=f(M, 30), fill=(206, 220, 216))
d.text((80, 484), "без набора кнопками на пульте.", font=f(M, 30), fill=(206, 220, 216))

def pill(x, y, text):
    ft = f(M, 24); w = int(d.textlength(text, font=ft)) + 44
    d.rounded_rectangle((x, y, x + w, y + 52), radius=26, fill=(255, 255, 255, 26), outline=(82, 219, 200, 140), width=2)
    d.text((x + 22, y + 12), text, font=ft, fill="white")
    return x + w + 14
x = 80
for t in ("Без регистрации", "Stalker-портал", "Файл с телефона"):
    x = pill(x, 590, t)

# TV with a QR on screen
tx, ty, tw, th = 800, 110, 400, 270
d.rounded_rectangle((tx, ty, tx + tw, ty + th), radius=22, fill=(10, 18, 16), outline=(82, 219, 200, 200), width=4)
d.rounded_rectangle((tx + 190, ty + th + 6, tx + 250, ty + th + 18), radius=6, fill=(82, 219, 200, 120))
qr = segno.make(BOT, error="m", boost_error=False)
buf = io.BytesIO(); qr.save(buf, kind="png", scale=1, border=1, dark="#101614", light="#FFFFFF")
qi = Image.open(buf).convert("RGB"); n = qi.size[0]
cell = max(1, 170 // n); qi = qi.resize((n * cell, n * cell), Image.NEAREST)
bg.paste(qi, (tx + (tw - qi.size[0]) // 2, ty + (th - qi.size[1]) // 2))

# phone
px0, py0, pw, ph = 1010, 430, 190, 250
d.rounded_rectangle((px0, py0, px0 + pw, py0 + ph), radius=30, fill=(14, 21, 19), outline=(255, 255, 255, 190), width=4)
d.rounded_rectangle((px0 + 70, py0 + 12, px0 + 120, py0 + 20), radius=4, fill=(255, 255, 255, 90))
d.rounded_rectangle((px0 + 20, py0 + 60, px0 + pw - 20, py0 + 112), radius=14, fill=(255, 255, 255, 30))
d.text((px0 + 32, py0 + 76), "https://…", font=f(M, 22), fill=(206, 220, 216))
d.rounded_rectangle((px0 + 20, py0 + 170, px0 + pw - 20, py0 + 224), radius=16, fill=(82, 219, 200))
d.text((px0 + 46, py0 + 183), "Отправить", font=f(B, 21), fill=(4, 14, 11))

os.makedirs(os.path.dirname(OUT), exist_ok=True)
bg.save(OUT, quality=92)
print("saved", OUT)
