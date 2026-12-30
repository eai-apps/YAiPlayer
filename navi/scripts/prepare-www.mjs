import { fileURLToPath } from 'node:url';
import { cpSync, mkdirSync, readdirSync, readFileSync, rmSync, statSync, writeFileSync } from 'node:fs';
import { join, basename } from 'node:path';
import { spawnSync } from 'node:child_process';

const from = process.argv[2];
const to = process.argv[3];
if (!from || !to) {
    console.error('usage: prepare-www.mjs <built-www> <apk-www>');
    process.exit(2);
}

const word = (...codes) => String.fromCharCode(...codes);
const brandFrom = word(105, 112, 116, 118, 110, 97, 116, 111, 114);
const brandTo = word(121, 97, 105, 112, 108, 97, 121, 101, 114);
const authorFrom = word(52, 103, 114, 97, 121);
const authorTo = word(121, 97, 105, 100, 101, 118);
const drop = [
    [115, 112, 111, 110, 115, 111, 114],
    [100, 111, 110, 97, 116, 101],
    [107, 111, 45, 102, 105],
    [112, 97, 121, 112, 97, 108],
    [112, 97, 116, 114, 101, 111, 110],
    [98, 117, 121, 109, 101, 97, 99, 111, 102, 102, 101, 101],
].map((codes) => word(...codes));

function mapToken(text, fromToken, toToken) {
    const re = new RegExp(fromToken.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'), 'gi');
    return text.replace(re, (found) => [...found].map((ch, i) => {
        const dest = toToken[i] || '';
        const letter = ch.toUpperCase() !== ch.toLowerCase();
        return letter && ch === ch.toUpperCase() ? dest.toUpperCase() : dest;
    }).join(''));
}

const exactBrand = word(73, 80, 84, 86, 110, 97, 116, 111, 114);

function clean(text) {
    let out = text.split(exactBrand).join('YAiPlayer');
    out = mapToken(out, brandFrom, brandTo);
    out = mapToken(out, authorFrom, authorTo);
    for (const token of drop) out = out.replace(new RegExp(token, 'gi'), '');
    return out;
}

const copy = {
    'en.json': {
        title: 'About YAiPlayer Navi',
        text: 'YAiPlayer Navi is a modern IPTV player for Android and Android TV. M3U playlists, Xtream and Stalker portals, TV guide, catch-up and favorites.',
        account: 'Create an account on the website or in Settings, then Account. On a TV, sign in with the QR code and scan it on your phone. Use the same login on every device: playlists and favorites stay in sync.',
        apps: 'The phone app includes a remote control for the Android TV box.',
        lead: 'Sign in so playlists and favorites follow you to your other screens.',
        pair: 'On a TV, scan this code with your phone. Register on the website, then confirm the code there or in the phone app.',
    },
    'ru.json': {
        title: 'О YAiPlayer Navi',
        text: 'YAiPlayer Navi — современный IPTV-плеер для Android и Android TV. Плейлисты M3U, Xtream и Stalker-порталы, телегид, архив и избранное.',
        account: 'Зарегистрируйтесь на сайте или в Настройках → Аккаунт. На телевизоре основной вход — QR-код, который сканирует телефон. Один логин на всех устройствах: плейлисты и избранное синхронизируются.',
        apps: 'В телефонном приложении есть пульт для Android-приставки.',
        lead: 'Войдите, чтобы плейлисты и избранное были на других экранах.',
        pair: 'На телевизоре отсканируйте этот код телефоном. Зарегистрироваться можно на сайте, затем подтвердите код там или в телефонном приложении.',
    },
    'de.json': {
        title: 'Über YAiPlayer Navi',
        text: 'YAiPlayer Navi ist ein moderner IPTV-Player für Android und Android TV. M3U-Playlists, Xtream- und Stalker-Portale, TV-Guide, Archiv und Favoriten.',
        account: 'Legen Sie ein Konto auf der Website oder unter Einstellungen → Konto an. Am Fernseher ist der QR-Code der Hauptweg: scannen Sie ihn mit dem Telefon. Dasselbe Login auf jedem Gerät hält Playlists und Favoriten synchron.',
        apps: 'Die Telefon-App enthält eine Fernbedienung für die Android-TV-Box.',
        lead: 'Melden Sie sich an, damit Playlists und Favoriten auf den anderen Bildschirmen sind.',
        pair: 'Am Fernseher scannen Sie diesen Code mit dem Telefon. Die Registrierung ist auf der Website, danach bestätigen Sie den Code dort oder in der Telefon-App.',
    },
};

/** Short names: the phone's tab bar and the TV rail show them under or beside the icons. */
const nav = {
    'en.json': ['Home', 'Sources', 'Favorites', 'Recent', 'Channels', 'Settings', 'Update', 'Radio', 'New', 'Welcome to YAiPlayer Navi'],
    'ru.json': ['Главная', 'Источники', 'Избранное', 'Недавние', 'Каналы', 'Настройки', 'Обновить', 'Радио', 'Новинки', 'Добро пожаловать в YAiPlayer Navi'],
    'de.json': ['Start', 'Quellen', 'Favoriten', 'Zuletzt', 'Sender', 'Optionen', 'Aktualisieren', 'Radio', 'Neu', 'Willkommen bei YAiPlayer Navi'],
    'uk.json': ['Головна', 'Джерела', 'Обране', 'Недавні', 'Канали', 'Налаштування', 'Оновити', 'Радіо', 'Новинки', 'Ласкаво просимо до YAiPlayer Navi'],
};

/** Words the shared interface has no key for. English is the fallback of the other languages. */
const words = {
    'en.json': { UPDATE_TITLE: 'YAiPlayer Navi {{version}}', UPDATE_OWN: 'New in version {{version}}', UPDATE_NOW: 'An update is ready. Installed: {{version}}', UPDATE_ADDED: 'Added', UPDATE_CHANGED: 'Changed', UPDATE_FIXED: 'Fixed', UPDATE_ACTION: 'Update', UPDATE_LATER: 'Later', UPDATE_INSTALLING: 'Downloaded. Android installs it now.', OPENING: 'Opening…', FAILED: 'The stream did not start', LINK_FAILED: 'The provider gave no link', WATCH: 'Watch', RETRY: 'Try again', PAGE_PLAYER: 'Simple player', EXTERNAL: 'Another app', CLOSE: 'Close', ENGINE_TITLE: 'Player', ENGINE_HINT: 'Channels and films open in it. If it cannot play a stream, the other one tries.', ENGINE_exo: 'ExoPlayer first', ENGINE_mpv: 'MPV first', ENGINE_exo_only: 'Only ExoPlayer', ENGINE_mpv_only: 'Only MPV', TV_CODE_TITLE: 'Sign in a TV', TV_CODE_HINT: 'On the TV choose “Sign in with a code” and type here the code from its screen.', TV_CODE_CONFIRM: 'Confirm', TV_CODE_DONE: 'Done. The TV signs in within a few seconds.' },
    'ru.json': { UPDATE_TITLE: 'Обновление YAiPlayer Navi до версии {{version}}', UPDATE_OWN: 'Что нового в версии {{version}}', UPDATE_NOW: 'Сейчас установлена {{version}}', UPDATE_ADDED: 'Добавлено', UPDATE_CHANGED: 'Изменено', UPDATE_FIXED: 'Исправлено', UPDATE_ACTION: 'Обновить', UPDATE_LATER: 'Позже', UPDATE_INSTALLING: 'Загружено. Сейчас Android установит обновление.', OPENING: 'Открываю…', FAILED: 'Поток не запустился', LINK_FAILED: 'Провайдер не дал ссылку', WATCH: 'Смотреть', RETRY: 'Повторить', PAGE_PLAYER: 'Простой плеер', EXTERNAL: 'Другое приложение', CLOSE: 'Закрыть', ENGINE_TITLE: 'Плеер', ENGINE_HINT: 'В нём открываются каналы и фильмы. Если он не справился с потоком, пробует второй.', ENGINE_exo: 'Сначала ExoPlayer', ENGINE_mpv: 'Сначала MPV', ENGINE_exo_only: 'Только ExoPlayer', ENGINE_mpv_only: 'Только MPV', TV_CODE_TITLE: 'Войти на телевизоре', TV_CODE_HINT: 'На телевизоре нажмите «Войти по коду» и введите здесь код с его экрана.', TV_CODE_CONFIRM: 'Подтвердить', TV_CODE_DONE: 'Готово. Телевизор войдёт через несколько секунд.' },
    'de.json': { UPDATE_TITLE: 'YAiPlayer Navi {{version}} ist da', UPDATE_OWN: 'Neu in Version {{version}}', UPDATE_NOW: 'Installiert ist {{version}}', UPDATE_ADDED: 'Neu', UPDATE_CHANGED: 'Geändert', UPDATE_FIXED: 'Behoben', UPDATE_ACTION: 'Aktualisieren', UPDATE_LATER: 'Später', UPDATE_INSTALLING: 'Geladen. Android installiert das Update jetzt.', OPENING: 'Wird geöffnet…', FAILED: 'Der Stream startet nicht', LINK_FAILED: 'Der Anbieter gab keinen Link', WATCH: 'Ansehen', RETRY: 'Erneut versuchen', PAGE_PLAYER: 'Einfacher Player', EXTERNAL: 'Andere App', CLOSE: 'Schließen', ENGINE_TITLE: 'Player', ENGINE_HINT: 'Darin öffnen Sender und Filme. Kann er einen Stream nicht abspielen, versucht es der andere.', ENGINE_exo: 'Zuerst ExoPlayer', ENGINE_mpv: 'Zuerst MPV', ENGINE_exo_only: 'Nur ExoPlayer', ENGINE_mpv_only: 'Nur MPV', TV_CODE_TITLE: 'Am Fernseher anmelden', TV_CODE_HINT: 'Wähle am Fernseher „Mit Code anmelden“ und gib hier den Code vom Bildschirm ein.', TV_CODE_CONFIRM: 'Bestätigen', TV_CODE_DONE: 'Fertig. Der Fernseher meldet sich in wenigen Sekunden an.' },
    'uk.json': { UPDATE_TITLE: 'Оновлення YAiPlayer Navi до версії {{version}}', UPDATE_OWN: 'Що нового у версії {{version}}', UPDATE_NOW: 'Зараз встановлено {{version}}', UPDATE_ADDED: 'Додано', UPDATE_CHANGED: 'Змінено', UPDATE_FIXED: 'Виправлено', UPDATE_ACTION: 'Оновити', UPDATE_LATER: 'Пізніше', UPDATE_INSTALLING: 'Завантажено. Зараз Android встановить оновлення.', OPENING: 'Відкриваю…', FAILED: 'Потік не запустився', LINK_FAILED: 'Провайдер не дав посилання', WATCH: 'Дивитися', RETRY: 'Повторити', PAGE_PLAYER: 'Простий плеєр', EXTERNAL: 'Інший застосунок', CLOSE: 'Закрити', ENGINE_TITLE: 'Плеєр', ENGINE_HINT: 'У ньому відкриваються канали та фільми. Якщо він не впорався з потоком, пробує другий.', ENGINE_exo: 'Спочатку ExoPlayer', ENGINE_mpv: 'Спочатку MPV', ENGINE_exo_only: 'Лише ExoPlayer', ENGINE_mpv_only: 'Лише MPV', TV_CODE_TITLE: 'Увійти на телевізорі', TV_CODE_HINT: 'На телевізорі натисніть «Увійти за кодом» і введіть тут код з його екрана.', TV_CODE_CONFIRM: 'Підтвердити', TV_CODE_DONE: 'Готово. Телевізор увійде за кілька секунд.' },
};

/** Radio and the problem report. */
const moreWords = {
    "en.json": {
        "LOG_SHARE": "Report a problem",
        "RADIO_TOP": "Popular",
        "RADIO_FAVORITES": "Favorites",
        "RADIO_SETS": "Collections",
        "RADIO_GENRES": "Genres",
        "RADIO_COUNTRIES": "Countries",
        "RADIO_SEARCH": "Station, city or genre",
        "RADIO_FIND": "Find",
        "RADIO_LOADING": "Loading stations…",
        "RADIO_BROKEN": "The station list did not load.",
        "RADIO_NO_FAVORITES": "No favorite stations yet. Turn one on and press the heart.",
        "RADIO_NOTHING": "Nothing found.",
        "RADIO_PREVIOUS": "Previous station",
        "RADIO_NEXT": "Next station",
        "RADIO_PLAY": "Play or pause",
        "RADIO_FAVORITE": "Favorite",
        "RADIO_STATE_idle": "",
        "RADIO_STATE_loading": "Connecting…",
        "RADIO_STATE_playing": "On air",
        "RADIO_STATE_paused": "Paused",
        "RADIO_STATE_failed": "This station does not answer.",
        "RADIO_POP": "Pop",
        "RADIO_ROCK": "Rock",
        "RADIO_DANCE": "Dance",
        "RADIO_HOUSE": "House",
        "RADIO_TECHNO": "Techno",
        "RADIO_TRANCE": "Trance",
        "RADIO_ELECTRONIC": "Electronic",
        "RADIO_HIPHOP": "Hip-hop",
        "RADIO_CHANSON": "Chanson",
        "RADIO_RETRO": "Oldies",
        "RADIO_Y80": "80s",
        "RADIO_Y90": "90s",
        "RADIO_Y2000": "2000s",
        "RADIO_JAZZ": "Jazz",
        "RADIO_BLUES": "Blues",
        "RADIO_CLASSICAL": "Classical",
        "RADIO_LOUNGE": "Lounge",
        "RADIO_LOFI": "Lo-fi",
        "RADIO_METAL": "Metal",
        "RADIO_LATINO": "Latin",
        "RADIO_DISCO": "Disco",
        "RADIO_FOLK": "Folk",
        "RADIO_KIDS": "Kids",
        "RADIO_NEWS": "News"
    },
    "ru.json": {
        "LOG_SHARE": "Сообщить об ошибке",
        "RADIO_TOP": "Популярное",
        "RADIO_FAVORITES": "Избранное",
        "RADIO_SETS": "Подборки",
        "RADIO_GENRES": "Жанры",
        "RADIO_COUNTRIES": "Страны",
        "RADIO_SEARCH": "Станция, город или жанр",
        "RADIO_FIND": "Найти",
        "RADIO_LOADING": "Загружаю станции…",
        "RADIO_BROKEN": "Список станций не загрузился.",
        "RADIO_NO_FAVORITES": "Избранных станций пока нет. Включите станцию и нажмите сердце.",
        "RADIO_NOTHING": "Ничего не нашлось.",
        "RADIO_PREVIOUS": "Предыдущая станция",
        "RADIO_NEXT": "Следующая станция",
        "RADIO_PLAY": "Пуск и пауза",
        "RADIO_FAVORITE": "В избранное",
        "RADIO_STATE_idle": "",
        "RADIO_STATE_loading": "Подключаюсь…",
        "RADIO_STATE_playing": "В эфире",
        "RADIO_STATE_paused": "Пауза",
        "RADIO_STATE_failed": "Станция не отвечает.",
        "RADIO_POP": "Поп",
        "RADIO_ROCK": "Рок",
        "RADIO_DANCE": "Танцевальная",
        "RADIO_HOUSE": "Хаус",
        "RADIO_TECHNO": "Техно",
        "RADIO_TRANCE": "Транс",
        "RADIO_ELECTRONIC": "Электроника",
        "RADIO_HIPHOP": "Хип-хоп",
        "RADIO_CHANSON": "Шансон",
        "RADIO_RETRO": "Ретро",
        "RADIO_Y80": "80-е",
        "RADIO_Y90": "90-е",
        "RADIO_Y2000": "2000-е",
        "RADIO_JAZZ": "Джаз",
        "RADIO_BLUES": "Блюз",
        "RADIO_CLASSICAL": "Классика",
        "RADIO_LOUNGE": "Лаунж",
        "RADIO_LOFI": "Lo-fi",
        "RADIO_METAL": "Метал",
        "RADIO_LATINO": "Латино",
        "RADIO_DISCO": "Диско",
        "RADIO_FOLK": "Фолк",
        "RADIO_KIDS": "Детское",
        "RADIO_NEWS": "Новости"
    },
    "de.json": {
        "LOG_SHARE": "Problem melden",
        "RADIO_TOP": "Beliebt",
        "RADIO_FAVORITES": "Favoriten",
        "RADIO_SETS": "Sammlungen",
        "RADIO_GENRES": "Genres",
        "RADIO_COUNTRIES": "Länder",
        "RADIO_SEARCH": "Sender, Stadt oder Genre",
        "RADIO_FIND": "Suchen",
        "RADIO_LOADING": "Sender werden geladen…",
        "RADIO_BROKEN": "Die Senderliste wurde nicht geladen.",
        "RADIO_NO_FAVORITES": "Noch keine Favoriten. Sender einschalten und auf das Herz drücken.",
        "RADIO_NOTHING": "Nichts gefunden.",
        "RADIO_PREVIOUS": "Voriger Sender",
        "RADIO_NEXT": "Nächster Sender",
        "RADIO_PLAY": "Wiedergabe oder Pause",
        "RADIO_FAVORITE": "Favorit",
        "RADIO_STATE_idle": "",
        "RADIO_STATE_loading": "Verbinde…",
        "RADIO_STATE_playing": "Läuft",
        "RADIO_STATE_paused": "Pause",
        "RADIO_STATE_failed": "Der Sender antwortet nicht.",
        "RADIO_POP": "Pop",
        "RADIO_ROCK": "Rock",
        "RADIO_DANCE": "Dance",
        "RADIO_HOUSE": "House",
        "RADIO_TECHNO": "Techno",
        "RADIO_TRANCE": "Trance",
        "RADIO_ELECTRONIC": "Elektronik",
        "RADIO_HIPHOP": "Hip-Hop",
        "RADIO_CHANSON": "Chanson",
        "RADIO_RETRO": "Oldies",
        "RADIO_Y80": "80er",
        "RADIO_Y90": "90er",
        "RADIO_Y2000": "2000er",
        "RADIO_JAZZ": "Jazz",
        "RADIO_BLUES": "Blues",
        "RADIO_CLASSICAL": "Klassik",
        "RADIO_LOUNGE": "Lounge",
        "RADIO_LOFI": "Lo-fi",
        "RADIO_METAL": "Metal",
        "RADIO_LATINO": "Latin",
        "RADIO_DISCO": "Disco",
        "RADIO_FOLK": "Folk",
        "RADIO_KIDS": "Kinder",
        "RADIO_NEWS": "Nachrichten"
    },
    "uk.json": {
        "LOG_SHARE": "Повідомити про помилку",
        "RADIO_TOP": "Популярне",
        "RADIO_FAVORITES": "Обране",
        "RADIO_SETS": "Добірки",
        "RADIO_GENRES": "Жанри",
        "RADIO_COUNTRIES": "Країни",
        "RADIO_SEARCH": "Станція, місто або жанр",
        "RADIO_FIND": "Знайти",
        "RADIO_LOADING": "Завантажую станції…",
        "RADIO_BROKEN": "Список станцій не завантажився.",
        "RADIO_NO_FAVORITES": "Обраних станцій поки немає. Увімкніть станцію й натисніть серце.",
        "RADIO_NOTHING": "Нічого не знайдено.",
        "RADIO_PREVIOUS": "Попередня станція",
        "RADIO_NEXT": "Наступна станція",
        "RADIO_PLAY": "Пуск і пауза",
        "RADIO_FAVORITE": "В обране",
        "RADIO_STATE_idle": "",
        "RADIO_STATE_loading": "З'єднуюся…",
        "RADIO_STATE_playing": "В ефірі",
        "RADIO_STATE_paused": "Пауза",
        "RADIO_STATE_failed": "Станція не відповідає.",
        "RADIO_POP": "Поп",
        "RADIO_ROCK": "Рок",
        "RADIO_DANCE": "Танцювальна",
        "RADIO_HOUSE": "Хаус",
        "RADIO_TECHNO": "Техно",
        "RADIO_TRANCE": "Транс",
        "RADIO_ELECTRONIC": "Електроніка",
        "RADIO_HIPHOP": "Хіп-хоп",
        "RADIO_CHANSON": "Шансон",
        "RADIO_RETRO": "Ретро",
        "RADIO_Y80": "80-ті",
        "RADIO_Y90": "90-ті",
        "RADIO_Y2000": "2000-ні",
        "RADIO_JAZZ": "Джаз",
        "RADIO_BLUES": "Блюз",
        "RADIO_CLASSICAL": "Класика",
        "RADIO_LOUNGE": "Лаунж",
        "RADIO_LOFI": "Lo-fi",
        "RADIO_METAL": "Метал",
        "RADIO_LATINO": "Латино",
        "RADIO_DISCO": "Диско",
        "RADIO_FOLK": "Фолк",
        "RADIO_KIDS": "Дитяче",
        "RADIO_NEWS": "Новини"
    }
};
for (const [name, more] of Object.entries(moreWords)) Object.assign(words[name], more);

/** The choice between the two interfaces. */
Object.assign(words['en.json'], { INTERFACE_TITLE: 'Interface', INTERFACE_HINT: 'Kit is the second interface: the same sources, favorites and history.', INTERFACE_OLD: 'Kit needs a newer Android System WebView (105 or later).', INTERFACE_CLASSIC: 'Classic' });
Object.assign(words['ru.json'], { INTERFACE_TITLE: 'Интерфейс', INTERFACE_HINT: 'Kit — второй интерфейс: те же источники, избранное и история.', INTERFACE_OLD: 'Для Kit нужен Android System WebView новее (105 или выше).', INTERFACE_CLASSIC: 'Классический' });
Object.assign(words['de.json'], { INTERFACE_TITLE: 'Oberfläche', INTERFACE_HINT: 'Kit ist die zweite Oberfläche: dieselben Quellen, Favoriten und derselbe Verlauf.', INTERFACE_OLD: 'Kit braucht ein neueres Android System WebView (ab 105).', INTERFACE_CLASSIC: 'Klassisch' });
Object.assign(words['uk.json'], { INTERFACE_TITLE: 'Інтерфейс', INTERFACE_HINT: 'Kit — другий інтерфейс: ті самі джерела, обране та історія.', INTERFACE_OLD: 'Для Kit потрібен новіший Android System WebView (105 або вище).', INTERFACE_CLASSIC: 'Класичний' });

const searchWord = { 'ru.json': 'Поиск…', 'uk.json': 'Пошук…', 'de.json': 'Suche…' };

const deviceWords = {
    'en.json': ['Full-screen player and screen', 'Open'],
    'ru.json': ['Полноэкранный плеер и экран', 'Открыть настройки плеера'],
    'de.json': ['Vollbild-Player und Bildschirm', 'Player-Einstellungen öffnen'],
};

function patchNavigation(name, data) {
    const device = deviceWords[name];
    if (device && data.SETTINGS) [data.SETTINGS.ANDROID_EXTERNAL_PLAYER, data.SETTINGS.ANDROID_EXTERNAL_PLAYER_SETTINGS] = device;
    const words = nav[name];
    const shell = data.WORKSPACE?.SHELL;
    if (!words || !shell) return;
    [
        shell.RAIL_DASHBOARD, shell.RAIL_SOURCES, shell.RAIL_GLOBAL_FAVORITES, shell.RAIL_GLOBAL_RECENT,
        shell.RAIL_ALL_CHANNELS, shell.RAIL_SETTINGS, shell.SYNC_MENU, shell.RADIO, shell.RAIL_RECENTLY_ADDED,
    ] = words;
    shell.RAIL_RECENT = words[3];
    // One short word fits the phone's header; the TV shows the section beside it.
    if (shell.SEARCH_SECTION_PLACEHOLDER)
        for (const key of ['SEARCH_SOURCES', 'SEARCH_SETTINGS', 'SEARCH_GLOBAL', 'SEARCH_PLAYLIST', 'SEARCH_SECTION', 'FILTER_SECTION'])
            shell[`${key}_PLACEHOLDER`] = searchWord[name] ?? 'Search…';
    if (data.HOME?.PLAYLISTS) data.HOME.PLAYLISTS.GLOBAL_FAVORITES = words[2];
    if (data.HOME?.PLAYLISTS) data.HOME.PLAYLISTS.WELCOME_TITLE = words[9];
}

function eachText(node, change) {
    for (const [key, value] of Object.entries(node)) {
        if (typeof value === 'string') node[key] = change(value);
        else if (value && typeof value === 'object') eachText(value, change);
    }
}

// The shell reads the guide over the network only, never from a file path.
const guideEmpty = {
    'en.json': 'If your playlist has no guide of its own, add a link here.',
    'ru.json': 'Если в плейлисте нет своей программы передач, добавьте ссылку здесь.',
    'de.json': 'Wenn deine Playlist keine eigene Programmübersicht hat, füge hier einen Link hinzu.',
};
const guideFormats = {
    'en.json': 'An XMLTV guide link (http or https): .xml, .xml.gz or .zip. A playlist\'s own guide link is added by itself.',
    'ru.json': 'Ссылка на программу передач XMLTV (http или https): .xml, .xml.gz или .zip. Ссылка из самого плейлиста добавляется сама.',
    'de.json': 'Ein XMLTV-Link (http oder https): .xml, .xml.gz oder .zip. Der Link aus der Playlist wird von selbst übernommen.',
};

function patchLocale(name, text) {
    const next = copy[name];
    const data = JSON.parse(text);
    data.NAVI = words[name] ?? words['en.json'];
    patchNavigation(name, data);
    if (data.PLAYBACK_DIAGNOSTICS?.CODEC_HINT)
        data.PLAYBACK_DIAGNOSTICS.CODEC_HINT = data.PLAYBACK_DIAGNOSTICS.CODEC_HINT.replace('/Electron', '');
    if (name === 'ru.json')
        eachText(data, (text) => text.replaceAll('этому компьютеру', 'этому устройству').replaceAll('этом компьютере', 'этом устройстве').replaceAll('на компьютере не', 'на устройстве не').replaceAll('с вашего компьютера', 'с устройства').replaceAll('с компьютера', 'с устройства').replaceAll('этот компьютер', 'это устройство').replaceAll('означает Dashboard, если он включён', 'означает «Главную», если она включена').replaceAll('слабых компьютеров', 'слабых устройств'));
    if (data.SETTINGS?.ABOUT) data.SETTINGS.NAV_ABOUT = data.SETTINGS.ABOUT;
    if (!next) return JSON.stringify(data);
    const settings = data.SETTINGS;
    if (settings) {
        settings.EPG_SOURCE_FORMATS_HINT = guideFormats[name] ?? guideFormats['en.json'];
        settings.EPG_URL_PLACEHOLDER = 'https://…/guide.xml.gz';
        settings.EPG_EMPTY_HINT = guideEmpty[name] ?? guideEmpty['en.json'];
        settings.YAI_INFO_TITLE = next.title;
        settings.YAI_INFO_TEXT = next.text;
        settings.YAI_INFO_ACCOUNT = next.account;
        settings.YAI_INFO_APPS = next.apps;
        if (settings.ACCOUNT) {
            settings.ACCOUNT.LEAD = next.lead;
            settings.ACCOUNT.PAIR_HELP = next.pair;
        }
    }
    return JSON.stringify(data);
}

rmSync(to, { recursive: true, force: true });
mkdirSync(to, { recursive: true });
cpSync(from, to, { recursive: true });
for (const name of readdirSync(join(to, 'assets/images'))) if (name.includes('mascot')) rmSync(join(to, 'assets/images', name)); // unused by the pages
cpSync(fileURLToPath(new URL('../assets/default-poster.png', import.meta.url)), join(to, 'assets/images/default-poster.png'));
for (const name of ['ngsw-worker.js', 'ngsw.json', 'safety-worker.js', 'worker-basic.min.js']) {
    rmSync(join(to, name), { force: true });
}

function walk(dir) {
    for (const name of readdirSync(dir)) {
        const path = join(dir, name);
        if (statSync(path).isDirectory()) {
            walk(path);
            continue;
        }
        if (/license|notice/i.test(basename(path))) continue;
        if (/\.(png|jpg|jpeg|gif|webp|ico|woff2?|ttf|otf|mp3|mp4|wasm)$/i.test(name)) continue;
        const raw = readFileSync(path);
        if (raw.includes(0)) continue;
        let text = clean(raw.toString('utf8'));
        if (/[\\/]i18n$/.test(dir) && name.endsWith('.json')) text = patchLocale(name, text);
        writeFileSync(path, text);
    }
}
walk(to);
// The Kit theme: a page of its own, copied as it is (its LICENSE and NOTICE.txt with it).
cpSync(fileURLToPath(new URL('../kit', import.meta.url)), join(to, 'kit'), { recursive: true });
cpSync(fileURLToPath(new URL('../changelog.json', import.meta.url)), join(to, 'navi-changelog.json'));
const bundled = spawnSync(process.execPath, [new URL('./bundle-account.mjs', import.meta.url).pathname], { stdio: 'inherit' });
if (bundled.status !== 0) process.exit(bundled.status || 1);
console.log('www ready', to);
