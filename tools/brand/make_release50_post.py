#!/usr/bin/env python3
"""Слайды поста о релизе 5.0 (владелец 31.12: «чтобы был вау-эффект»).
Снимки тем — из проверки тем в CI (ветка ci-shots), пустые видео и логотипы заполнены демо-картинками (r50_art)."""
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


def s_three(i, n):
    im = head("Один плеер —", "три характера", "Classic, Vizo и Mate: выберите свой.", i, n, "YAiPlayer 5.0")
    classic = Image.open(os.path.join(m.SRC, "tv-live.png")).convert("RGB")
    put(im, classic, 60, 400, 700, angle=5, color=BLUEG)
    put(im, mate_list(), 840, 400, 700, angle=-5, color=PINK)
    put(im, icons("vizo-tv-A-channels.png"), 390, 490, 820, color=TEAL)
    return im


def s_vizo_home(i, n):
    im = head("Vizo:", "всё на виду", "Крупные плитки: каналы, архив, избранное и радио — в один клик", i, n, "на Android TV")
    put(im, shot("vizo-tv-1-home.png"), 200, 330, 1200, color=TEAL)
    return im


def s_vizo_split(i, n):
    im = head("Смотрите", "и выбирайте", "Канал идёт, а рядом программа и архив передач", i, n, "тема Vizo")
    put(im, vizo_split(), 200, 330, 1200, color=AMBER)
    return im


def s_vizo_grid(i, n):
    im = head("Каналы —", "как витрина", "Плитка, список, сетка или плакаты: листать одно удовольствие", i, n, "тема Vizo")
    put(im, icons("vizo-tv-A-channels.png"), 200, 330, 1200, color=BLUEG)
    return im


def s_vizo_phone(i, n):
    im = head("Та же красота", "в кармане", "Vizo на телефоне: пальцем, быстро, всё под рукой", i, n, "на Android-телефоне")
    put(im, shot("vizo-phone-1-list.png"), 250, 350, 330, radius=44, pad=8, angle=6, color=PINK)
    put(im, icons("vizo-phone-6-grid.png", 2), 1020, 350, 330, radius=44, pad=8, angle=-6, color=TEAL)
    put(im, shot("vizo-phone-3-menu.png"), 610, 330, 380, radius=48, pad=8, color=BLUEG)
    return im


def s_mate(i, n):
    im = head("Mate:", "ничего лишнего", "Категории и каналы выезжают сбоку, картинка всегда перед глазами", i, n, "на Android TV")
    put(im, mate_list(), 200, 330, 1200, color=PINK)
    return im


def s_mate_now(i, n):
    im = head("Всё о передаче", "за секунду", "Что идёт, сколько осталось — и нужные кнопки прямо под пультом", i, n, "тема Mate")
    put(im, shot("mate-tv-4-settings.png").crop((0, 0, 1850, 1080)), 70, 390, 900, color=BLUEG)
    put(im, mate_now(), 1030, 340, 470, color=AMBER)
    return im


def s_fog(i, n):
    im = head("Канал", "в тумане", "Листаете список, а эфир мягко идёт за ним. Ничего не пропустите", i, n, "на Android TV")
    put(im, vizo_fog(), 200, 330, 1200, color=AMBER)
    return im


def s_cabinet(i, n):
    im = head("Кабинет", "прямо в Telegram", "Наш бот теперь управляет вашими плейлистами", i, n, "бот YAiPlayer")
    d = ImageDraw.Draw(im)
    rows = [("➕", "Добавить плейлист или портал", TEAL), ("👁", "Посмотреть свои ссылки", BLUEG), ("✏️", "Изменить адрес и название", AMBER),
            ("🗑", "Удалить или перенести в другой профиль", PINK), ("🔑", "Восстановить пароль и увидеть устройства", TEAL)]
    y = 340
    for k, (_, text, col) in enumerate(rows):
        glow(im, [140, y + 10, 1460, y + 90], col, 60, 40)
        d = ImageDraw.Draw(im)
        d.rounded_rectangle([140, y, 1460, y + 102], radius=28, fill=(14, 28, 54, 255), outline=col + (255,), width=3)
        ic = art.icon(70, 70, k).convert("RGBA")
        im.alpha_composite(m.rounded(ic, 18), (164, y + 16))
        d.text((264, y + 30), text, font=m.f("Onest-SemiBold.ttf", 36), fill=m.INK)
        y += 122
    return im


def s_site(i, n):
    im = head("Сайт тоже", "обновился", "Избранное прямо на сайте, просмотр в браузере (бета), новости", i, n, "yaiplayer.pages.dev")
    a = Image.open(os.path.join(m.SRC, "r50-site-news.png")).convert("RGB")
    b = Image.open(os.path.join(m.SRC, "r50-site-watch.png")).convert("RGB")
    put(im, a, 60, 350, 900, radius=20, pad=8, angle=3, color=BLUEG)
    put(im, b, 660, 460, 900, radius=20, pad=8, angle=-3, color=TEAL)
    return im


SLIDES = [s_three, s_vizo_home, s_vizo_split, s_vizo_phone, s_mate, s_mate_now, s_fog, s_cabinet, s_site]


def main():
    os.makedirs(OUT, exist_ok=True)
    Image.open(os.path.join(m.OUT, "release-407", "poster.png")).convert("RGB").save(os.path.join(OUT, "slide-01.jpg"), quality=90, optimize=True)
    total = len(SLIDES) + 1
    for i, fn in enumerate(SLIDES, 2):
        fn(i, total).convert("RGB").save(os.path.join(OUT, f"slide-{i:02d}.jpg"), quality=88, optimize=True, progressive=True)
    print("ok", total)


if __name__ == "__main__":
    sys.exit(main())
