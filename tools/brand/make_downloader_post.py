#!/usr/bin/env python3
"""Постер поста «Установка по коду Downloader» -> docs/posts/downloader/slide-01.jpg (1280x720).
Запуск из корня репозитория: python3 tools/brand/make_downloader_post.py   (нужен: pip install segno)"""
import io, os
import segno
from PIL import Image, ImageDraw, ImageFont

ROOT = os.path.join(os.path.dirname(__file__), "..", "..")
OUT = os.path.join(ROOT, "docs", "posts", "downloader", "slide-01.jpg")
W, H = 1280, 720
B = "/usr/share/fonts/opentype/inter/Inter-Bold.otf"
M = "/usr/share/fonts/opentype/inter/Inter-Medium.otf"
f = lambda p, s: ImageFont.truetype(p, s)
BOT = "https://t.me/YAiPlayer_App_bot?start=dl"
TEAL = (82, 219, 200)

bg = Image.new("RGB", (W, H)); d0 = ImageDraw.Draw(bg)
for y in range(H):
    t = y / H
    d0.line((0, y, W, y), fill=(int(4 + 8 * t), int(14 + 12 * t), int(11 + 14 * t)))
d = ImageDraw.Draw(bg, "RGBA")
for r, a in ((460, 18), (320, 24), (200, 30)):
    d.ellipse((1060 - r, 210 - r, 1060 + r, 210 + r), fill=TEAL + (a,))

logo = Image.open(os.path.join(ROOT, "brand", "logo-512-square.png")).convert("RGBA").resize((88, 88))
m = Image.new("L", (88, 88), 0); ImageDraw.Draw(m).rounded_rectangle((0, 0, 87, 87), radius=22, fill=255)
bg.paste(logo, (80, 56), m)
d.text((188, 78), "YAiPlayer", font=f(B, 38), fill="white")

d.text((80, 180), "Введи код —", font=f(B, 76), fill="white")
d.text((80, 270), "и плеер уже", font=f(B, 76), fill="white")
d.text((80, 360), "в телевизоре", font=f(B, 76), fill=TEAL)
d.text((80, 478), "Установка через Downloader стала ещё проще", font=f(M, 28), fill=(206, 220, 216))

x = 80
for label in ("Android ТВ", "Android телефон", "Windows", "macOS", "Релиз и бета"):
    w = d.textlength(label, font=f(M, 23)) + 36
    d.rounded_rectangle((x, 540, x + w, 592), radius=26, fill=TEAL + (32,), outline=TEAL + (160,), width=2)
    d.text((x + 18, 552), label, font=f(M, 23), fill="white")
    x += w + 12
d.text((80, 634), "Актуальный код пришлёт Telegram-бот  @YAiPlayer_App_bot", font=f(B, 27), fill=TEAL)

# QR to the bot
d.rounded_rectangle((880, 90, 1200, 470), radius=28, fill=(255, 255, 255, 255))
buf = io.BytesIO(); segno.make(BOT, error="m").save(buf, kind="png", scale=1, border=1, dark="#101614", light="#FFFFFF")
qi = Image.open(buf).convert("RGB"); n = qi.size[0]; cell = 280 // n
qi = qi.resize((n * cell, n * cell), Image.NEAREST)
bg.paste(qi, (1040 - qi.size[0] // 2, 240 - qi.size[1] // 2))
t = "Наведи камеру — бот"
d.text((1040 - d.textlength(t, font=f(B, 24)) / 2, 412), t, font=f(B, 24), fill=(4, 14, 11))

os.makedirs(os.path.dirname(OUT), exist_ok=True)
bg.save(OUT, quality=92)
print("saved", OUT)
