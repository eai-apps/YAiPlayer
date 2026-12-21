#!/usr/bin/env python3
"""Постер поста «Установка по коду Downloader» -> docs/posts/downloader/slide-01.jpg (1280x720).
Запуск из корня репозитория: python3 tools/brand/make_downloader_post.py   (нужен: pip install segno)"""
import io, os, sys
import segno
from PIL import Image, ImageDraw

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import make_posts as mp  # noqa: E402  our background and fonts, the same as the other channel posters

ROOT = os.path.join(os.path.dirname(__file__), "..", "..")
OUT = os.path.join(ROOT, "docs", "posts", "downloader", "slide-01.jpg")
W, H = 1280, 720
BOT = "https://t.me/YAiPlayer_App_bot?start=dl"
TEAL = mp.ACCENT
FONT = {"b": "Unbounded-Bold.ttf", "m": "Onest-SemiBold.ttf"}
f = lambda kind, size: mp.f(FONT[kind], size)

mp.W, mp.H = W, H
bg = mp.background()
mp.brand_row(bg, "IPTV-плеер для Android TV и смартфонов")
d = ImageDraw.Draw(bg, "RGBA")

d.text((80, 192), "Введи код —", font=f("b", 56), fill=mp.INK)
d.text((80, 266), "и плеер уже", font=f("b", 56), fill=mp.INK)
d.text((80, 340), "в телевизоре", font=f("b", 56), fill=TEAL)
d.text((80, 448), "Установка через Downloader стала ещё проще", font=f("m", 27), fill=mp.MUTED)

x = 80
for label in ("Android ТВ", "Android телефон", "Windows", "macOS", "Релиз и бета"):
    w = d.textlength(label, font=f("m", 22)) + 36
    d.rounded_rectangle((x, 540, x + w, 592), radius=26, fill=(19, 36, 66, 255), outline=TEAL, width=2)
    d.text((x + 18, 552), label, font=f("m", 22), fill=mp.INK)
    x += w + 12
d.text((80, 634), "Актуальный код пришлёт Telegram-бот  @YAiPlayer_App_bot", font=f("m", 27), fill=TEAL)

# QR to the bot
d.rounded_rectangle((880, 90, 1200, 470), radius=28, fill=(255, 255, 255, 255))
buf = io.BytesIO(); segno.make(BOT, error="m").save(buf, kind="png", scale=1, border=1, dark="#101614", light="#FFFFFF")
qi = Image.open(buf).convert("RGB"); n = qi.size[0]; cell = 280 // n
qi = qi.resize((n * cell, n * cell), Image.NEAREST)
bg.paste(qi, (1040 - qi.size[0] // 2, 240 - qi.size[1] // 2))
t = "Наведи камеру — бот"
d.text((1040 - d.textlength(t, font=f("m", 23)) / 2, 412), t, font=f("m", 23), fill=mp.PAPER_BOTTOM)

os.makedirs(os.path.dirname(OUT), exist_ok=True)
bg.convert("RGB").save(OUT, quality=92)
print("saved", OUT)
