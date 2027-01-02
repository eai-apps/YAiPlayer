#!/usr/bin/env python3
"""Посты-витрины в Telegram (владелец 21.11, п.84–88): rich-сообщение — слайдшоу постерных скриншотов,
крупные заголовки, раскрывающиеся блоки, кнопки внутри поста.

Виды (папка docs/posts/<вид>: post.html + slide-NN.jpg, слайды рисует tools/brand/make_posts.py):
  tv     — плеер на приставке Android TV
  phone  — приложение для Android-телефона
  site   — новый сайт, регистрация и синхронизация
  ad     — большой рекламный пост для пересылки в другие каналы (все возможности)
  qr     — «Плейлист за 2 секунды»: ввод плейлиста/портала/файла по QR-коду с телефона (раз в неделю)
  downloader — установка по коду приложения Downloader (разовый пост, запускается вручную)
Расписание — .github/workflows/weekly-posts.yml.
Запуск: post_rich.py KIND [--dry-run]"""
from __future__ import annotations

import argparse
import glob
import os
import sys

sys.path.insert(0, os.path.dirname(__file__))
import post_release as pr  # noqa: E402
import post_showcase as ps  # noqa: E402

ROOT = os.path.join(os.path.dirname(__file__), "..")
SITE = "https://yaiplayer.pages.dev/"
CHANNEL = "https://t.me/YAiPlayer"
BOT = pr.BOT_URL
CHAT = pr.CHAT_URL

BUTTONS = {
    "tv": [[{"text": "📥 Скачать YAiPlayer", "url": BOT}], [{"text": "🌐 Сайт", "url": SITE}, {"text": "💬 Чат", "url": CHAT}]],
    "phone": [[{"text": "📥 Скачать YAiPlayer", "url": BOT}], [{"text": "🌐 Сайт", "url": SITE}, {"text": "💬 Чат", "url": CHAT}]],
    "site": [[{"text": "🌐 Открыть сайт", "url": SITE}], [{"text": "🔐 Зарегистрироваться", "url": SITE + "#/register"}, {"text": "📥 Скачать", "url": BOT}]],
    # The ad post is forwarded to other channels: everything a newcomer needs is in its own buttons.
    "qr": [[{"text": "📥 Скачать YAiPlayer", "url": BOT}], [{"text": "🌐 Сайт", "url": SITE}, {"text": "🔔 Канал", "url": CHANNEL}, {"text": "💬 Чат", "url": CHAT}]],
    "downloader": [[{"text": "🔢 Получить код и ссылку", "url": BOT}], [{"text": "🌐 Сайт", "url": SITE}, {"text": "📻 Радио", "url": "https://yaiplay-radio.pages.dev/"}], [{"text": "🔔 Канал", "url": CHANNEL}, {"text": "💬 Чат", "url": CHAT}]],
    "ad": [[{"text": "📥 Скачать YAiPlayer", "url": BOT}], [{"text": "🌐 Сайт", "url": SITE}, {"text": "🔔 Канал", "url": CHANNEL}, {"text": "💬 Чат", "url": CHAT}]],
    # Desktop (owner 19.12): Windows and macOS are downloaded from the same bot; weekly on Saturday.
    # Release 5.0 (owner 31.12), sent once by hand.
    # VIZO and Mate themes (owner 31.12, п.486), sent once by hand after he has seen it.
    # Smart TV: Samsung, LG, Media Station X (owner 02.01.2027), weekly on Sunday.
    "smarttv": [[{"text": "📥 Скачать плеер", "url": BOT}, {"text": "📻 Радио", "url": "https://yaiplay-radio.pages.dev/"}], [{"text": "🌐 Наш сайт", "url": SITE + "#/smarttv"}, {"text": "💬 Чат", "url": CHAT}]],
    "themes": [[{"text": "📥 Скачать YAiPlayer", "url": BOT}], [{"text": "🌐 Наш сайт", "url": SITE}, {"text": "📻 YAiPlay Radio", "url": "https://yaiplay-radio.pages.dev/"}], [{"text": "💬 Чат", "url": CHAT}]],
    "release50": [[{"text": "📥 Скачать YAiPlayer 5.0", "url": BOT}], [{"text": "🌐 Наш сайт", "url": SITE}, {"text": "📻 YAiPlay Radio", "url": "https://yaiplay-radio.pages.dev/"}], [{"text": "💬 Чат", "url": CHAT}]],
    "desktop": [[{"text": "⬇️ Windows в боте", "url": BOT}, {"text": "⬇️ macOS в боте", "url": BOT}],
                [{"text": "🌐 Наш сайт", "url": SITE + "#/download"}, {"text": "📻 YAiPlay Radio", "url": "https://yaiplay-radio.pages.dev/"}]],
}
FALLBACK_TITLE = {
    "smarttv": "📺 <b>YAiPlayer теперь на Smart TV</b>",
    "themes": "🎨 <b>VIZO и Mate: новое лицо вашего телевизора</b>",
    "release50": "🎄 <b>Обновление YAiPlayer до версии 5.0</b>",
    "tv": "📺 <b>YAiPlayer на приставке</b>",
    "phone": "📱 <b>YAiPlayer на телефоне</b>",
    "site": "🌐 <b>Новый сайт YAiPlayer</b>",
    "ad": "📺 <b>YAiPlayer — всё ваше ТВ в одном плеере</b>",
    "qr": "📲 <b>Плейлист в телевизор за 2 секунды</b>",
    "downloader": "🚀 <b>Установить YAiPlayer стало ещё проще</b>",
    "desktop": "🖥 <b>YAiPlayer на компьютере: Windows и macOS</b>",
}
# The weekly desktop post changes its heading and lead each week (owner 19.12: not the same text every time).
DESKTOP_HEADS = [
    ("🖥 YAiPlayer теперь на компьютере: Windows и macOS", "<b>Наконец-то!</b> По многочисленным заявкам — полноценная версия для ПК и Mac. Тот же быстрый, красивый и чёткий плеер, только на большом экране. Листайте скриншоты 👆"),
    ("💻 Любимые каналы — теперь и на ПК и Mac", "Смотрите телевидение на большом экране: <b>YAiPlayer для Windows и macOS</b> — быстро, красиво и без лишнего. Листайте скриншоты 👆"),
    ("🔄 Приставка, телефон, компьютер — всё синхронно", "Добавили канал в избранное на приставке — он уже на компьютере. <b>YAiPlayer для Windows и macOS</b> держит всё в одном аккаунте. Листайте скриншоты 👆"),
    ("📺 YAiPlayer для Windows и macOS: ставится один раз", "Установили — и дальше обновления приходят «по воздуху». Современный плеер для вашего компьютера. Листайте скриншоты 👆"),
]


def page(kind: str) -> tuple[list[str], str]:
    folder = os.path.join(ROOT, "docs", "posts", kind)
    slides = sorted(glob.glob(os.path.join(folder, "slide-*.jpg")))[:10]
    with open(os.path.join(folder, "post.html"), encoding="utf-8") as f:
        body = f.read().strip().replace("\n", "")
    show = "<tg-slideshow>" + "".join(f'<img src="tg://photo?id=s{i}"/>' for i in range(len(slides))) + "</tg-slideshow>"
    return slides, (show if len(slides) > 1 else '<img src="tg://photo?id=s0"/>') + body


def classic(html_text: str) -> str:
    """Rich HTML -> plain Telegram HTML, in case Telegram does not take the rich message."""
    import re
    t = html_text
    t = re.sub(r"<tg-slideshow>.*?</tg-slideshow>|<img[^>]*>", "", t)
    t = re.sub(r"<h[23]>(.*?)</h[23]>", r"\n<b>\1</b>\n", t)
    t = re.sub(r"<summary>(.*?)</summary>", r"\n<b>\1</b>\n", t)
    t = re.sub(r"<li>", "• ", t)
    t = re.sub(r"</li>|</p>", "\n", t)
    t = re.sub(r"</?(ul|details|p)>", "", t)
    return re.sub(r"\n{3,}", "\n\n", t).strip()


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("kind", choices=sorted(BUTTONS))
    ap.add_argument("--dry-run", action="store_true")
    a = ap.parse_args(argv)
    slides, html_text = page(a.kind)
    if a.kind == "desktop":
        import datetime
        head, lead = DESKTOP_HEADS[((datetime.date.today() - datetime.date(2026, 12, 19)).days // 7) % len(DESKTOP_HEADS)]
        import re
        html_text = re.sub(r"<h2>.*?</h2>", f"<h2>{head}</h2>", html_text, count=1)
        html_text = re.sub(r"<p><b>Наконец-то!</b>.*?</p>", f"<p>{lead}</p>", html_text, count=1)
    buttons = BUTTONS[a.kind]
    if a.dry_run:
        print(f"{a.kind}: {len(slides)} слайдов, {len(html_text)} знаков HTML")
        print(html_text[:600])
        return 0
    token = os.environ.get("TELEGRAM_BOT_TOKEN", "").strip()
    chat = os.environ.get("TELEGRAM_CHAT_ID", "").strip()
    if not token or not chat:
        print("Telegram не настроен, пост пропущен")
        return 0
    if ps.send_rich(token, chat, slides, html_text + ps.buttons_html(buttons), []):
        print("Пост опубликован, кнопки внутри поста")
        return 0
    if ps.send_rich(token, chat, slides, html_text, buttons):
        print("Пост опубликован, кнопки под постом")
        return 0
    print("Rich не прошёл — альбом и текст отдельно", file=sys.stderr)
    ok = ps.send_album(token, chat, slides, FALLBACK_TITLE[a.kind])
    ok = ok and pr.send_telegram_message(token, chat, classic(html_text)[:4000], buttons)
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
