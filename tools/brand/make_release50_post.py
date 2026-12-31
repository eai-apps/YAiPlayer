#!/usr/bin/env python3
"""Слайды поста о релизе 5.0 (владелец 31.12): обложка «Обновление», темы Vizo/Mate, «туман», сайт.
Скриншоты лежат в docs/posts/src/r50-*.png (экраны из проверки тем в CI, без логотипов каналов, и сайт)."""
import os
import shutil
import sys

from PIL import Image

sys.path.insert(0, os.path.dirname(__file__))
import make_posts as m  # noqa: E402

SLIDES = [
    ("r50-themes.png", "Три оформления на выбор", "Classic, Vizo и Mate. У каждого профиля может быть своё", "на Android TV"),
    ("r50-vizo-home.png", "Тема Vizo", "Крупные плитки: каналы, архив, избранное и радио", "на Android TV"),
    ("r50-vizo-split.png", "Vizo: видео и программа", "Канал идёт, а рядом программа и архив передач", "на Android TV"),
    ("r50-vizo-phone.png", "Vizo в телефоне", "Та же тема и тот же порядок, что на приставке", "на Android-телефоне"),
    ("r50-mate-list.png", "Тема Mate", "Категории и каналы в выезжающих панелях", "на Android TV"),
    ("r50-mate-now.png", "Mate: всё о передаче", "Что идёт сейчас, сколько осталось и нужные кнопки под рукой", "на Android TV"),
    ("r50-fog.png", "Канал в тумане", "Листаете список, а играющий канал виден за ним", "на Android TV"),
    ("r50-site-news.png", "Новости на сайте", "Что вышло в релизе и что пробуют в бете", "yaiplayer.pages.dev"),
    ("r50-site-watch.png", "Смотреть в браузере", "Расширение или плеер на сайте, с вашим аккаунтом (бета)", "yaiplayer.pages.dev"),
]


def frame(title, sub, label, i, total, src, width, _unused, wide):
    """Like make_posts.tv_slide, but the whole screen stays inside the slide."""
    im = m.background()
    m.brand_row(im, label)
    m.counter(im, i, total)
    shot = Image.open(os.path.join(m.SRC, src))
    if wide:
        m.text_block(im, 80, 170, 1300, title, sub, 50)
        dev = m.device(shot, width, 26, 10)
        im.alpha_composite(dev, ((m.W - dev.width) // 2, 290 - 80))
    else:
        m.text_block(im, 80, 330, 640, title, sub, 56)
        dev = m.device(shot, width, 26, 10)
        im.alpha_composite(dev, (m.W - dev.width - 40, 170 - 80))
    return im


def main():
    out = os.path.join(m.OUT, "release50")
    os.makedirs(out, exist_ok=True)
    poster = Image.open(os.path.join(m.OUT, "release-407", "poster.png")).convert("RGB")
    poster.save(os.path.join(out, "slide-01.jpg"), quality=90, optimize=True)
    total = len(SLIDES) + 1
    for i, (src, title, sub, label) in enumerate(SLIDES, 2):
        if "phone" in src:
            im = m.phone_slide(src, title, sub, label, i, total)
        elif "mate-now" in src:
            im = frame(title, sub, label, i, total, src, 560, 0, wide=False)
        else:
            im = frame(title, sub, label, i, total, src, 1180, 0, wide=True)
        im.convert("RGB").save(os.path.join(out, f"slide-{i:02d}.jpg"), quality=88, optimize=True, progressive=True)
    print("ok")


if __name__ == "__main__":
    sys.exit(main())
