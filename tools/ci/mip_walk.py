#!/usr/bin/env python3
"""Clicks through MIP Player on an emulator (owner 31.12: every menu point, on the television and the phone, before a beta).
usage: mip_walk.py tv|phone <package> <folder for pictures>. Talks to tools/ci/mip_panel.py on the host. A crash or a freeze fails."""
import os, re, subprocess, sys, time
import uiautomator2 as u2
KIND, PKG, OUT = sys.argv[1:4]
TV = KIND == "tv"
os.makedirs(OUT, exist_ok=True)
notes, bad, n = [], [], [0]
def sh(c, t=60): return subprocess.run(["adb", "shell", c], capture_output=True, text=True, timeout=t).stdout
d = u2.connect(); d.settings["wait_timeout"] = 1; d.jsonrpc.setConfigurator({"waitForIdleTimeout": 0, "waitForSelectorTimeout": 0})
def say(s): print(time.strftime("%H:%M:%S"), s, flush=True); notes.append(s)
def nodes():
    x = d.dump_hierarchy(); out = []
    for m in re.finditer(r"<node [^>]*>", x):
        t = m[0]; g = lambda k: (re.search(rf' {k}="([^"]*)"', t) or [0, ""])[1]
        b = list(map(int, re.findall(r"\d+", g("bounds"))))
        if len(b) == 4 and b[2] > b[0] and b[3] > b[1]: out.append((g("text") or g("content-desc"), b, g("focused") == "true", g("class")))
    return out
def texts(): return [t for t, *_ in nodes() if t]
def alive(where):
    log = subprocess.run(["adb", "logcat", "-d", "-b", "crash"], capture_output=True, text=True).stdout
    if "FATAL EXCEPTION" in log and PKG in log:
        bad.append(f"CRASH at {where}"); say(bad[-1]); print(log[:6000], flush=True); subprocess.run(["adb", "logcat", "-b", "crash", "-c"]); sh(f"monkey -p {PKG} -c android.intent.category.LAUNCHER 1"); time.sleep(12); return False
    anr = [t for t in texts() if "не отвечает" in t or "isn't responding" in t]
    if anr: bad.append(f"FREEZE at {where}: {anr[0]}"); say(bad[-1]); tap("Подождать", "Wait")
    return True
def focus_ok(where):
    """The app is in front but no window has the focus: buttons do nothing. What the system knows goes to the pictures."""
    for _ in range(5):
        w = sh("dumpsys window displays")
        if PKG not in w or "mCurrentFocus=null" not in w: return True
        time.sleep(1)
    bad.append(f"NO FOCUS at {where}"); say(bad[-1]); k = f"{OUT}/{KIND}-nofocus-{n[0]:03d}"
    open(k + ".txt", "w").write("\n\n".join(sh(c) for c in ("dumpsys window windows", "dumpsys window displays", "dumpsys activity top", "dumpsys input", f"debuggerd -b $(pidof {PKG})")))
    open(k + ".log", "w").write(subprocess.run(["adb", "logcat", "-d", "-v", "time", "-t", "1500"], capture_output=True, text=True).stdout)
    sh(f"am force-stop {PKG}"); sh(f"monkey -p {PKG} -c android.intent.category.LAUNCHER 1"); time.sleep(12); return False
def shot(name):
    n[0] += 1; f = f"{OUT}/{KIND}-{n[0]:03d}-{name}.png"
    try: d.screenshot(f)
    except Exception as e: say(f"no picture {name}: {e}")
    try: print("   ", " | ".join(texts())[:900], flush=True)
    except Exception as e: say(f"no texts {name}: {e}")
    alive(name)
    if TV: focus_ok(name)
def find(*labels, last=False, part=False):
    ns = nodes()
    for l in labels:
        hit = [x for x in ns if x[0] == l] or [x for x in ns if part and l.lower() in x[0].lower()]
        if hit: return hit[-1 if last else 0]
def wait(*labels, t=30, part=False):
    end = time.time() + t
    while time.time() < end:
        x = find(*labels, part=part)
        if x: return x
        time.sleep(1)
    say(f"NOT SEEN: {labels}"); return None
def tap(*labels, t=6, part=False, last=False, pause=2.5, long=False):
    end = time.time() + t
    while True:
        x = find(*labels, part=part, last=last)
        if x or time.time() > end: break
        time.sleep(0.7)
    if not x: say(f"MISS: {labels}"); return False
    b = x[1]; cx, cy = (b[0] + b[2]) // 2, (b[1] + b[3]) // 2
    if long: d.long_click(cx, cy, 1.0)
    else: d.click(cx, cy)
    time.sleep(pause); return True
def key(*ks, pause=0.6):
    for k in ks: sh(f"input keyevent {k}"); time.sleep(pause)
def back(k=1): key(*["BACK"] * k, pause=1.5)
def scroll_to(*labels, tries=8, part=False):
    for _ in range(tries):
        if find(*labels, part=part): return True
        if TV: key(*["DPAD_DOWN"] * 5, pause=0.15); time.sleep(0.5)
        else: d.swipe(0.5, 0.75, 0.5, 0.35, 0.3); time.sleep(0.8)
    return False
def step(f):
    try: f()
    except Exception as e: say(f"STEP {f.__name__} broke: {type(e).__name__} {e}"); shot(f"broken-{f.__name__}")

def login():
    sh(f"monkey -p {PKG} -c android.intent.category.LAUNCHER 1"); time.sleep(3); shot("intro"); wait("Вход", t=60); shot("login")
    if TV:
        tap("Логин:", part=True); sh("input text demo"); shot("login-field"); tap("ОК", "OK"); tap("Пароль:", part=True); sh("input text wrong"); tap("ОК", "OK")
        tap("Войти"); time.sleep(4); shot("login-wrong")
        tap("Пароль:", part=True); sh("input text demo"); tap("ОК", "OK"); tap("Войти")
    else:
        for i in (0, 1): d(className="android.widget.EditText", instance=i).set_text("demo"); time.sleep(1)
        shot("login-field")
        if "mInputShown=true" in sh("dumpsys input_method"): key("BACK", pause=1.5)
        tap("Войти")
    wait("Что смотрим?", t=60); time.sleep(2); shot("chooser")
    if not find("Что смотрим?"): bad.append("LOGIN did not pass"); done()
def dismiss():
    for _ in range(4):
        if not tap("Понятно", "Закрыть", "Позже", "Не сейчас", "OK", "ОК", "Хорошо", t=1, pause=1): return
def pick(what):
    """A point of «Что смотрим?»: on the television the button is the circle over its name."""
    if not TV:
        if not scroll_to(what, tries=3): say(f"MISS: {what}"); return False
        return tap(what)
    x = wait(what, t=6)
    if x: d.click((x[1][0] + x[1][2]) // 2, x[1][1] - (150 if what != "Выход" else -20)); time.sleep(2.5)
    return bool(x)
def enter(what):
    wait("Что смотрим?", t=20); pick(what); time.sleep(15); shot(f"enter-{what}"); dismiss(); time.sleep(3); shot(f"home-{what}")
    if TV and find("Что смотрим?"): bad.append(f"«{what}» did not open"); say(bad[-1])
def to_chooser():
    for _ in range(9):
        if find("Что смотрим?") and find("Плейлист"): return True
        if TV and find("Выйти?", "Выход из приложения", part=True): key("BACK")
        key("BACK", pause=1.8)
        if not PKG in sh("dumpsys activity activities | grep mResumedActivity"): sh(f"monkey -p {PKG} -c android.intent.category.LAUNCHER 1"); time.sleep(8)
    say("could not reach the chooser"); return False
def theme(name):
    if TV and not find("Меню"):
        for y in (720, 816):  # the rail's «Ещё»: the playlist's place, then the portal's (films and series above it)
            if not find("Тема оформления", part=True): d.click(70, y); time.sleep(4)
        shot("classic-more")
    if TV and find("Меню") and find("Все каналы"): tap("Настройки")
    if not find("Тема оформления", part=True) and (tap("Настройки", t=2) or tap("Ещё", t=2)): time.sleep(1)
    scroll_to("Тема оформления", part=True); tap("Тема оформления", part=True)
    shot(f"theme-cards-for-{name}"); tap(name, part=True, last=True); time.sleep(6); shot(f"theme-{name}")
def classic_walk():
    if find("Что смотрим?"): return
    names = ["Каналы", "Прямой эфир", "Телепрограмма", "Телегид", "Фильмы", "Сериалы", "Избранное", "Поиск", "Спорт", "Загрузки", "Ещё"]
    if TV:
        # The rail's icons have no names: by their place (1920x1080, the playlist's rail).
        for m, y in (("search", 272), ("live", 463), ("favourites", 527), ("sport", 591), ("guide", 656), ("more", 720)):
            d.click(70, y); time.sleep(5); shot(f"classic-{m}")
        d.click(70, 463); time.sleep(4); play_from_list("classic")
    else:
        for m in names:
            if find(m): tap(m); time.sleep(3); shot(f"classic-{m}")
def play_from_list(tag):
    x = find("Тест", "Портал Н", "Портал К", part=True)
    if not x: say(f"no channel to play in {tag}"); return
    tap(x[0]); time.sleep(6); shot(f"{tag}-preview"); time.sleep(4); shot(f"{tag}-preview-later")
    if TV: key("DPAD_CENTER"); time.sleep(7); shot(f"{tag}-fullscreen"); key("DPAD_UP"); time.sleep(5); shot(f"{tag}-zapped"); key("DPAD_CENTER", pause=2); shot(f"{tag}-controls"); back(2); time.sleep(2); shot(f"{tag}-back")
    else: time.sleep(3); d.click(0.5, 0.2); time.sleep(1); shot(f"{tag}-player"); back(1); time.sleep(7); shot(f"{tag}-back-fog")
def vizo_home():
    for _ in range(6):
        if find("Все каналы") and find("Меню"): return True
        back(1); time.sleep(1)
    say("no Vizo home"); shot("vizo-lost"); return False
def vizo_walk():
    if not vizo_home(): bad.append("no Vizo home"); return
    shot("vizo-home")
    for page in ("Меню", "Настройки"):
        if not tap(page): continue
        shot(f"vizo-{page}")
        for want in (("Добавить источник", "Плейлисты", "Войти в аккаунт / Гость") if page == "Настройки" else ()):
            if find(want): bad.append(f"VIZO still offers «{want}»"); say(bad[-1])
        if page == "Настройки" and not scroll_to("Выход"): say("no «Выход» in Vizo settings")
        if page == "Меню":
            scroll_to("Сообщение оператору"); tap("Сообщение оператору"); shot("vizo-message"); back(1)
        vizo_home()
    for m in ("Избранное", "Фильмы", "Сериалы", "Телепрограмма", "Спорт", "Записи и загрузки", "Пульт управления", "Обновить каналы и программу"):
        vizo_home()
        tap("Меню"); 
        if scroll_to(m, tries=3): tap(m, last=True); time.sleep(5); shot(f"vizo-menu-{m}")
        vizo_home()
    for m in ("Источники телепрограммы", "Все настройки"):
        tap("Настройки"); scroll_to(m, tries=3); tap(m); time.sleep(4); shot(f"vizo-settings-{m}")
        vizo_home()
    tap("Все каналы"); time.sleep(5); shot("vizo-channels"); play_from_list("vizo")
    vizo_home()
    for view in range(3):
        tap("Настройки"); tap("Вид каналов", part=True, pause=1); shot(f"vizo-view-{view}"); vizo_home(); tap("Все каналы"); time.sleep(4); shot(f"vizo-channels-view-{view}")
        vizo_home()
    tap("Настройки")
    for i in range(3): tap("Канал в тумане", "Туман", part=True, pause=1.5); shot(f"vizo-fog-{i}")
    back(1)
def mate_home():
    """The channels of the Mate theme, from wherever the walk stands; never one «Back» too many."""
    for _ in range(8):
        if PKG not in sh("dumpsys activity activities | grep mResumedActivity"): sh(f"monkey -p {PKG} -c android.intent.category.LAUNCHER 1"); time.sleep(10)
        if find("Что смотрим?"): pick("Плейлист"); time.sleep(8)
        if find("Тест", part=True) and find("Прямой эфир"): return True
        back(1); time.sleep(1)
    bad.append("no Mate home"); say(bad[-1]); shot("mate-lost"); return False
def mate_walk():
    if not mate_home(): return
    shot("mate-home"); time.sleep(4); shot("mate-home-later")
    for name in ("categories", "menu", "settings"): key("DPAD_LEFT", pause=1.5); shot(f"mate-{name}")
    # «Menu» right behind «Back» out of the guide: this is where the window once lost the focus for good (31.12).
    done_n = 0
    for i in range(10):
        if not mate_home(): return
        key("MENU", pause=2)
        if i % 2 == 0: ok = tap("Телепрограмма", t=4)
        else: key("DPAD_DOWN"); key("DPAD_CENTER", pause=2); ok = True
        time.sleep(3)
        if not ok or not find("Программа передач"): say(f"guide did not open, round {i}"); shot(f"mate-round-{i}-no-guide"); continue
        key("BACK", pause=(0, 0.3, 0.8, 1.5, 2.5)[i // 2]); key("MENU", pause=2); done_n += 1; shot(f"mate-round-{i}")
        if not find("Телепрограмма"): say(f"no menu after the guide, round {i}")
    say(f"guide, Back, Menu: {done_n} rounds")
    if done_n < 6: bad.append("too few rounds of guide, Back, Menu")
    for m in ("Поиск", "Спорт", "Записи и загрузки", "Сообщение оператору", "Радио", "Настройки"):
        if not mate_home(): return
        key("MENU", pause=2); scroll_to(m, tries=3)
        if tap(m, t=3): time.sleep(4); shot(f"mate-menu-{m}")
def radio():
    to_chooser(); pick("Радио"); time.sleep(12); shot("radio-home")
    if find("Аккаунт", "аккаунт", part=True): bad.append("the radio offers an account"); say(bad[-1])
    if TV: key("DPAD_DOWN", "DPAD_DOWN", pause=1); shot("radio-down"); key(*["DPAD_DOWN"] * 8, pause=0.5); shot("radio-lower"); key(*["DPAD_UP"] * 14, pause=0.3)
    else: d.swipe(0.5, 0.8, 0.5, 0.3, 0.3); time.sleep(2); shot("radio-lower"); d.swipe(0.5, 0.3, 0.5, 0.8, 0.3)
    for m in ("Моя страна", "Мне повезёт"):
        if tap(m, part=True, t=4): time.sleep(10); shot(f"radio-{m}"); back(1); time.sleep(2)
    shot("radio-after"); back(2)
def tiles():
    """Home's category tiles (owner 1.01): across the whole width, only the count under a tile, long words not broken."""
    to_chooser(); enter("Плейлист")
    if TV:
        key("DPAD_RIGHT", pause=1)
        for i in range(3): key(*["DPAD_DOWN"] * 2, pause=0.8); shot(f"tiles-{i}")
    else:
        for i in range(3): d.swipe(0.5, 0.8, 0.5, 0.35, 0.3); time.sleep(1.5); shot(f"tiles-{i}")
def gate_settings():
    to_chooser()
    if not pick("Настройки"): bad.append("no «Настройки» on the chooser"); return
    wait("Тема оформления", t=10, part=True); shot("gate-settings")
    for m in ("Туман", "Обновление видеоклуба", "Быстрый запуск", "Ежедневное обновление", "Сообщение оператору"):
        if not scroll_to(m, tries=4, part=True): bad.append(f"settings: no «{m}»"); say(bad[-1]); continue
        if not tap(m, part=True): continue
        shot(f"gate-{m}")
        if m == "Обновление видеоклуба": tap("Раз в неделю"); shot("gate-library-weekly")
        else: back(1)
        if find("Что смотрим?"): pick("Настройки")
    for _ in range(6):
        if find("Тема оформления", part=True): break
        back(1)
    shot("gate-settings-bottom")
def gate_theme(name):
    to_chooser(); pick("Настройки")
    for _ in range(6):
        if find("Тема оформления", part=True): break
        if TV: key(*["DPAD_UP"] * 6, pause=0.2)
        else: d.swipe(0.5, 0.35, 0.5, 0.8, 0.3); time.sleep(0.8)
    tap("Тема оформления", part=True); shot(f"theme-cards-for-{name}"); tap(name, part=True, last=True); time.sleep(5); shot(f"theme-{name}")
    back(1); enter("Плейлист"); shot(f"home-in-{name}")
def guide_sources():
    """No «add a guide» for subscribers (owner 1.01): Vizo's own way to the guide sources."""
    if not vizo_home(): bad.append("no Vizo home"); return
    tap("Настройки"); scroll_to("Источники телепрограммы", tries=3); tap("Источники телепрограммы"); time.sleep(4); shot("guide-sources")
    if find("Добавить", "Добавить источник", "+ Добавить EPG", "С телефона", part=True): bad.append("a guide can still be added"); say(bad[-1])
    vizo_home()
def videoclub():
    for what in ("Сериалы", "Фильмы", "Обновить портал"):
        to_chooser(); pick("Видеоклуб"); time.sleep(3); shot(f"videoclub-menu-for-{what}")
        if not tap(what): bad.append(f"video club: no «{what}»"); say(bad[-1]); continue
        time.sleep(15); dismiss(); shot(f"videoclub-{what}")
        if what == "Фильмы" and tap("Проверочный фильм", part=True, t=20): time.sleep(4); shot("film"); back(1)
def portal():
    to_chooser(); enter("Сталкер-портал"); time.sleep(20); shot("portal-later")
def done():
    open(f"{OUT}/{KIND}-notes.txt", "w").write("\n".join(notes + ["", "PROBLEMS:"] + bad))
    print("PROBLEMS:", bad); sys.exit(1 if bad else 0)
def finish():
    to_chooser(); pick("Выход"); shot("logout-question"); tap("Выйти (каналы", part=True); time.sleep(4); shot("after-logout")

step(login); step(portal); step(videoclub); step(gate_settings); step(tiles)
step(lambda: gate_theme("Vizo")); step(guide_sources); step(lambda: gate_theme("Classic"))
step(radio); step(finish)
done()
