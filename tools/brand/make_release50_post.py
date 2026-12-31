#!/usr/bin/env python3
"""Слайды поста о релизе 5.0 (владелец 31.12: «чтобы был вау-эффект»).
Экраны приставки — фото владельца (r50_photos); телефон — из проверки тем в CI с демо-значками (r50_art)."""
import os
import sys

from PIL import Image, ImageDraw, ImageFilter

sys.path.insert(0, os.path.dirname(__file__))
import make_posts as m  # noqa: E402
import r50_art as art  # noqa: E402

SHOTS = os.environ.get("SHOTS", "/tmp/shots50")
OUT = os.path.join(m.OUT, "release50")
W, H = m.W, m.H
BLUE = (36, 83, 198)


def shot(name):
    return Image.open(os.path.join(SHOTS, name)).convert("RGB")


def vizo_split():
    return art.fill(shot("vizo-tv-9-split.png"), (22, 50, 74), lambda w, h, n: art.landscape(w, h, 0), tol=4, min_size=300)


def icons(name, shift=0):
    return art.fill(shot(name), BLUE, lambda w, h, n: art.icon(w, h, n + shift), tol=14)


def mate_list():
    return art.fill(shot("mate-tv-2-categories.png"), (36, 67, 61), lambda w, h, n: art.landscape(w, h, 1), tol=9, box=(1200, 0, 1920, 700), min_size=200)


def mate_now():
    im = art.fill(shot("mate-tv-7-now-pane.png"), (0, 0, 0), lambda w, h, n: art.landscape(w, h, 2), tol=1, box=(0, 0, 800, 500), min_size=200)
    return im.crop((0, 0, 760, 1010))


def vizo_fog():
    return art.fog(shot("vizo-tv-9-fog.png"))


def glow(im, box, color, alpha=120, blur=110):
    g = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    ImageDraw.Draw(g).rounded_rectangle(box, radius=80, fill=color + (alpha,))
    im.alpha_composite(g.filter(ImageFilter.GaussianBlur(blur)))


def put(im, img, x, y, width, radius=26, pad=10, angle=0, color=None):
    dev = m.device(img, width, radius, pad)
    if angle:
        dev = dev.rotate(angle, resample=Image.BICUBIC, expand=True)
    if color:
        glow(im, [x + 20, y + 20, x + width - 20, y + int(width * img.height / img.width) - 20], color)
    # m.device keeps an 80 px shadow margin around the frame
    layer = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    layer.paste(dev, (x - 80, y - 80), dev)
    im.alpha_composite(layer)


def head(title, accent, sub, i, total, label):
    im = m.background()
    m.brand_row(im, label)
    m.counter(im, i, total)
    d = ImageDraw.Draw(im)
    ft, fs = m.f("Unbounded-Bold.ttf", 62), m.f("Onest-Regular.ttf", 32)
    d.text((80, 168), title, font=ft, fill=m.INK)
    d.text((80 + d.textlength(title + " ", font=ft), 168), accent, font=ft, fill=m.CYAN)
    d.text((82, 256), sub, font=fs, fill=m.MUTED)
    return im


TEAL, PINK, BLUEG, AMBER = (45, 212, 191), (236, 72, 153), (59, 130, 246), (245, 158, 11)


def ph(name):
    return Image.open(os.path.join(m.SRC, "ph-" + name + ".jpg")).convert("RGB")


def big(i, n, title, accent, sub, label, name, color):
    im = head(title, accent, sub, i, n, label)
    put(im, ph(name), 210, 312, 1180, color=color)
    return im


def two(i, n, title, accent, sub, label, back, front, c1, c2):
    im = head(title, accent, sub, i, n, label)
    put(im, ph(back), 60, 325, 940, angle=2, color=c1)
    put(im, ph(front), 610, 465, 940, angle=-2, color=c2)
    return im


def s_three(i, n):
    return big(i, n, "Один плеер —", "три характера", "Классика, VIZO и Mate: переключаются в настройках за секунду", "YAiPlayer 5.0", "themes", TEAL)


def s_vizo_home(i, n):
    return big(i, n, "VIZO:", "всё на виду", "Крупные плитки: избранное, архив, радио и фильмы в один клик", "на Android TV", "vizo-home", TEAL)


def s_vizo_grid(i, n):
    return big(i, n, "Каналы —", "как витрина", "Что сейчас идёт и сколько осталось, видно прямо на плитке", "тема VIZO", "vizo-grid", PINK)


def s_vizo_split(i, n):
    return big(i, n, "Смотрите", "и выбирайте", "Эфир идёт, а рядом программа на сегодня, завтра и архив", "тема VIZO", "vizo-play", AMBER)


def s_vizo_phone(i, n):
    im = head("Та же красота", "в кармане", "Vizo на телефоне: пальцем, быстро, всё под рукой", i, n, "на Android-телефоне")
    put(im, shot("vizo-phone-1-list.png"), 250, 350, 330, radius=44, pad=8, angle=6, color=PINK)
    put(im, icons("vizo-phone-6-grid.png", 2), 1020, 350, 330, radius=44, pad=8, angle=-6, color=TEAL)
    put(im, shot("vizo-phone-3-menu.png"), 610, 330, 380, radius=48, pad=8, color=BLUEG)
    return im


def s_mate_menu(i, n):
    return big(i, n, "Mate:", "ничего лишнего", "Меню и категории выезжают сбоку, каналы всегда перед глазами", "на Android TV", "mate-menu", BLUEG)


def s_mate_guide(i, n):
    return two(i, n, "Программа", "и туман", "Эфир мягко идёт за списком, а передачи видны по часам", "тема Mate", "mate-list", "mate-guide", TEAL, BLUEG)


def s_radio(i, n):
    return two(i, n, "Новое", "радио", "Станции всего мира: обложки, страны, спектр и клип на YouTube", "в YAiPlayer", "radio-home", "radio-play", PINK, AMBER)


def s_site_bot(i, n):
    im = head("Сайт и бот", "тоже новые", "Кабинет в Telegram и избранное прямо на сайте", i, n, "yaiplayer.pages.dev")
    rows = [("Добавить плейлист или портал", TEAL), ("Посмотреть свои ссылки", BLUEG), ("Изменить адрес и название", AMBER),
            ("Удалить или перенести", PINK), ("Восстановить пароль", TEAL)]
    y = 350
    for k, (text, col) in enumerate(rows):
        glow(im, [80, y + 10, 700, y + 90], col, 60, 40)
        d = ImageDraw.Draw(im)
        d.rounded_rectangle([80, y, 700, y + 100], radius=26, fill=(14, 28, 54, 255), outline=col + (255,), width=3)
        im.alpha_composite(m.rounded(art.icon(62, 62, k).convert("RGBA"), 16), (102, y + 19))
        d.text((188, y + 31), text, font=m.f("Onest-SemiBold.ttf", 31), fill=m.INK)
        y += 118
    a = Image.open(os.path.join(m.SRC, "r50-site-news.png")).convert("RGB")
    b = Image.open(os.path.join(m.SRC, "r50-site-watch.png")).convert("RGB")
    put(im, a, 760, 355, 760, radius=20, pad=8, angle=3, color=BLUEG)
    put(im, b, 800, 610, 760, radius=20, pad=8, angle=-3, color=TEAL)
    return im


SLIDES = [s_three, s_vizo_home, s_vizo_grid, s_vizo_split, s_mate_menu, s_mate_guide, s_radio, s_vizo_phone, s_site_bot]


def main():
    os.makedirs(OUT, exist_ok=True)
    Image.open(os.path.join(m.OUT, "release-407", "poster.png")).convert("RGB").save(os.path.join(OUT, "slide-01.jpg"), quality=90, optimize=True)
    total = len(SLIDES) + 1
    for i, fn in enumerate(SLIDES, 2):
        fn(i, total).convert("RGB").save(os.path.join(OUT, f"slide-{i:02d}.jpg"), quality=88, optimize=True, progressive=True)
    print("ok", total)


if __name__ == "__main__":
    sys.exit(main())
