#!/usr/bin/env python3
"""Слайды поста о темах VIZO и Mate (владелец 31.12, п.486): вертикальные и крупные —
экран приставки целиком и увеличенный фрагмент под ним.
Запуск из корня: SHOTS=/tmp/shots50 python3 tools/brand/make_themes_post.py"""
import os
import sys

from PIL import Image, ImageDraw

sys.path.insert(0, os.path.dirname(__file__))
import make_posts as m  # noqa: E402
import make_release50_post as r  # noqa: E402

m.W = m.H = None
W, H = 1080, 1350
m.W, m.H, r.W, r.H = W, H, W, H
OUT = os.path.join(m.OUT, "themes")


def head(line1, accent, sub, i, n, label):
    im = m.background()
    m.brand_row(im, label)
    d = ImageDraw.Draw(im)
    d.text((W - 80, 80), f"{i} / {n}", font=m.f("Onest-SemiBold.ttf", 28), fill=m.MUTED, anchor="ra")
    ft, fs = m.f("Unbounded-Bold.ttf", 74), m.f("Onest-Regular.ttf", 36)
    d.text((64, 160), line1, font=ft, fill=m.INK)
    d.text((64, 252), accent, font=ft, fill=m.CYAN)
    y = 366
    for line in m.wrap(sub, fs, W - 128, d):
        d.text((66, y), line, font=fs, fill=m.MUTED)
        y += 46
    return im


def screen(i, n, a, b, sub, label, name, crop, color):
    im = head(a, b, sub, i, n, label)
    full = r.ph(name)
    r.put(im, full, 40, 480, 1000, radius=28, pad=8, color=color)
    part = full.crop(crop)
    k = min(940 / part.width, 420 / part.height)
    width = int(part.width * k)
    r.put(im, part, (W - width) // 2, H - int(part.height * k) - 46, width, radius=30, pad=10, color=color)
    return im


def cover(i, n):
    im = head("Новые темы", "VIZO и Mate", "Ваш телевизор выглядит так, как нравится вам. Листайте 👉".replace(" 👉", ""), i, n, "YAiPlayer 5.0")
    r.put(im, r.ph("vizo-home"), 50, 500, 900, radius=28, pad=8, angle=4, color=r.TEAL)
    r.put(im, r.ph("mate-menu"), 130, 860, 900, radius=28, pad=8, angle=-4, color=r.BLUEG)
    return im


def phone(i, n):
    im = head("VIZO", "и в телефоне", "Те же плитки и стекло под пальцем на Android-телефоне", i, n, "на Android-телефоне")
    r.put(im, r.shot("vizo-phone-1-list.png"), 50, 640, 300, radius=40, pad=8, angle=6, color=r.PINK)
    r.put(im, r.icons("vizo-phone-6-grid.png", 2), 730, 640, 300, radius=40, pad=8, angle=-6, color=r.TEAL)
    r.put(im, r.shot("vizo-phone-3-menu.png"), 330, 510, 420, radius=48, pad=8, color=r.BLUEG)
    return im


def main():
    os.makedirs(OUT, exist_ok=True)
    s = lambda *a: (lambda i, n: screen(i, n, *a))  # noqa: E731
    slides = [
        cover,
        s("Выберите", "свой стиль", "Классика, VIZO или Mate: меняется в настройках, у каждого профиля своя", "три темы", "themes", (395, 280, 1545, 810), r.TEAL),
        s("VIZO:", "всё на виду", "Крупные плитки: избранное, архив, радио и фильмы на главном экране", "тема VIZO", "vizo-home", (0, 110, 980, 640), r.PINK),
        s("Каналы", "как витрина", "Что идёт сейчас и сколько осталось, видно прямо на плитке", "тема VIZO", "vizo-grid", (0, 120, 980, 590), r.AMBER),
        s("Смотрите", "и выбирайте", "Эфир идёт, а рядом программа на сегодня, завтра и архив", "тема VIZO", "vizo-play", (1095, 0, 1915, 560), r.TEAL),
        s("Mate:", "меню сбоку", "Меню и категории выезжают, каналы всегда перед глазами", "тема Mate, Android TV", "mate-menu", (0, 0, 1020, 560), r.BLUEG),
        s("Канал", "в тумане", "Эфир мягко виден за списком, а передачи расписаны по часам", "тема Mate", "mate-guide", (590, 40, 1180, 440), r.BLUEG),
        phone,
    ]
    for i, fn in enumerate(slides, 1):
        fn(i, len(slides)).convert("RGB").save(os.path.join(OUT, f"slide-{i:02d}.jpg"), quality=88, optimize=True, progressive=True)
    print("ok", len(slides))


if __name__ == "__main__":
    sys.exit(main())
