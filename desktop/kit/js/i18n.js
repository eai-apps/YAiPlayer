// @ts-check
// The interface language.
//
// English is the default and at the same time the list that missing keys
// fall back to: if a string is left undone, the screen shows English text
// rather than a key name. English and Finnish are written here; the other
// languages are in js/locales/, one module each, and only the one in use
// is loaded (loadLanguage) — the other dictionaries would otherwise be parsed
// at every start for the one that is read.
//
// The language changes without reloading the page. That works because the
// app repaints its views from state anyway — all that is needed on top is
// a pass over the static HTML, see applyStatic.
//
// The formatters (js/format.js) do not live here, but they follow the same
// choice: localeTag() gives them an Intl tag.

// Each language by its own name, as a reader looking for theirs knows it.
export const LANGUAGES = {
  en: 'English', ru: 'Русский', de: 'Deutsch', uk: 'Українська',
};
export const DEFAULT_LANGUAGE = 'en';

// en-GB rather than en: in an IPTV app the time is 21:30, not 9:30 PM, and
// the day comes before the month.
const LOCALE_TAG = {
  en: 'en-GB', fi: 'fi-FI', sv: 'sv-SE', nb: 'nb-NO', da: 'da-DK', de: 'de-DE', nl: 'nl-NL',
  fr: 'fr-FR', es: 'es-ES', pt: 'pt-BR', it: 'it-IT', pl: 'pl-PL', tr: 'tr-TR',
  cs: 'cs-CZ', hu: 'hu-HU', ro: 'ro-RO', hr: 'hr-HR', sq: 'sq-AL', el: 'el-GR', ru: 'ru-RU', uk: 'uk-UA',
  bg: 'bg-BG', sk: 'sk-SK', sl: 'sl-SI', sr: 'sr-Latn-RS', lt: 'lt-LT', lv: 'lv-LV', et: 'et-EE', id: 'id-ID', vi: 'vi-VN',
};

// What a browser may call a language the app speaks under another code:
// Norwegian comes as no, nb or nn, and the app writes Bokmål.
// Serbian is written in the Latin script here (see js/locales/sr.js), the
// one its readers online and in providers' lists use, and the one readers in
// Montenegro, where the browser may say cnr or sh, read too. Bosnian is
// closest to Croatian: both write ijekavian.
const ALIASES = { no: 'nb', nn: 'nb', sh: 'sr', cnr: 'sr', bs: 'hr' };

/** The app's code for a browser's language tag, or null if it does not speak it. */
export function supportedLanguage(tag) {
  const base = String(tag || '').toLowerCase().split('-')[0];
  const code = ALIASES[base] || base;
  return Object.hasOwn(LANGUAGES, code) ? code : null;
}

const STRINGS = {
  en: {
    "setup.m3u.hint": "Paste the address your provider gave you. If it has a username and password in it, they fill in the connection fields; any other M3U playlist address is used as it is.",
    "view.list": "Show as a list",
    "view.grid": "Show as covers",
    "view.label": "View",
    "organize.savefailed": "Could not save. Your changes are still here. Try again.",
    "programmes.placeholder": "Channel, programme title or description…",
    "programmes.scope": "Channels to search",
    "programmes.group": "This category's channels",
    "programmes.all": "All channels",
    "programmes.period": "Programme period",
    "programmes.upcoming": "Now and upcoming",
    "programmes.past": "Past programmes",
    "programmes.anytime": "Past and upcoming",
    "programmes.search": "Search programmes",
    "programmes.results": "Programme search results",
    "programmes.cancel": "Stop search",
    "programmes.clear": "Back to guide",
    "programmes.searching": "Searching programmes: “{query}”",
    "programmes.found": "Results: {count}",
    "programmes.channels": "{done}/{total} channels with programme data searched",
    "programmes.failed": "{count} channels could not be searched",
    "programmes.error": "Could not load programme data. Try the search again.",
    "programmes.heavy": "{count} channels have programme data. Searching them all fetches every one’s whole programme table, which takes a while.",
    "programmes.continue": "Search all {count}",
    "guide.startover": "Start from the beginning",
    "guide.returnlive": "Back to live",
    "guide.startover.note": "Start from the beginning depends on your provider. The catch-up may end at the latest available moment.",
    "guide.archiveended": "Catch-up playback ended. You can return to live TV.",
    /* ------------------------------------------------------------ top bar */
    'tab.live': 'Channels',
    'tab.movie': 'Movies',
    'tab.series': 'Series',
    'tab.fav': 'Favourites',
    'tab.recent': 'History',
    'search.placeholder': 'Search by name…',
    'search.live': 'Search all channels…',
    'search.movie': 'Search all movies…',
    'search.series': 'Search all series…',
    'search.fav': 'Search favourites…',
    'search.recent': 'Search history…',
    'search.episodes': 'Search these episodes…',
    'search.category': 'Search this category…',
    'search.clear': 'Clear search',
    'field.clear': 'Clear',
    'search.all': 'Search all',
    'search.limited.countries': 'Countries searched: {n}/{total}',
    'search.limited.categories': 'Categories searched: {n}/{total}',
    'layout.views': 'Browse and watch',
    'layout.browse': 'Browse',
    'layout.player': 'Player',
    'skip.list': 'Skip to the list',
    'filters.active': 'Active filters',
    'filters.remove': 'Remove filter: {filter}',
    'btn.guide': 'Programme guide',
    'btn.guide.title': 'Programme guide and catch-up (g)',
    'btn.refresh': 'Refresh lists',
    'btn.refresh.title': 'Fetch the lists again from the server',
    'btn.settings': 'Settings',
    'btn.help': 'Help',
    'btn.help.title': 'Keyboard shortcuts and how the player is put together',
    'screen.enter': 'Full screen',
    'screen.leave': 'Leave full screen',
    'help.title': 'Help',
    'help.shortcuts': 'Keyboard shortcuts',
    'help.more': 'More shortcuts',
    'help.key.search': 'Go to the search box',
    'help.key.move': 'Move in the list',
    'help.key.open': 'Play, or open a series',
    'help.key.back': 'Back out of a series or a category',
    'help.key.remove': 'Remove the history row the cursor is on',
    'help.key.pause': 'Pause and continue. A click on the picture of a movie or an episode does the same.',
    'help.key.fullscreen': 'Full screen',
    'help.key.mute': 'Mute',
    'help.key.audio': 'The next audio track, when the file has more than one',
    'help.key.star': 'Star the row, category or topic the cursor is on',
    'help.key.nextprev': 'The next or the previous item in the list',
    'help.key.lastchannel': 'Back to the channel watched before this one',
    'help.key.guide': 'Open and close the programme guide',
    'help.key.external': 'Hand the stream to an external player, after a confirmation',
    'help.key.cast': 'Cast to a Chromecast',
    'help.key.help': 'This list',
    'help.key.tab': 'Move between the areas of the page. The arrows move inside the sidebar, the tabs, the topics and the list.',
    'help.guide.keys': 'In the programme guide the arrows move between channels and programmes, PgUp and PgDn a screen at a time, Home returns to the present, + and − change the timeline’s scale, Enter starts playback and Esc closes the guide.',
    'help.back': 'The browser’s back button leaves the player rather than stepping back inside it. The address bar always names where you are, so reloading returns to the same place, and Back stays the way out. Inside the app, the ← Back link above the list and the Backspace key step back one level.',
    'help.full': 'The full user guide',
    'help.privacy': 'Privacy policy',
    'help.licences': 'Licences',
    'help.touch.full': 'Double-tap the picture, or tap the button in its corner, for full screen. Swipe down on the picture to leave it.',
    'help.touch.menu': 'The ⋯ button on a row opens its menu.',
    'help.touch.guide': 'In the programme guide, drag to move in time and tap a programme to read about it.',
    'help.remote': 'Remote control',
    'help.remote.move': 'Move on the page; in a list, from row to row',
    'help.remote.ok': 'Choose. On a channel, a movie or an episode: play it. On the channel that is playing: full screen.',
    'help.remote.hold': 'OK held down',
    'help.remote.star': 'On a channel: its menu, which begins with the favourite. On a country, a topic or a card: add it to the favourites or remove it.',
    'help.remote.backkey': 'Back',
    'help.remote.back': 'Close what is open, then return to the list, and from the list to the start page. From the start page: press twice to leave the app.',
    'remote.back.again': 'Press Back again to leave the app',
    'help.remote.full': 'In full screen',
    'help.remote.fullkeys': '↑ ↓ change the channel, ← → move ten seconds in a movie or an episode, OK pauses',
    'help.app.hold': 'Touch and hold',
    'help.app.menu': 'On a channel, a movie or an episode: its menu, the same as behind ⋯',
    'help.app.home': 'Home screen',
    'help.app.pip': 'Go there while something plays, and the picture stays on top in a small window. Tap it for pause, the next and the previous channel, and the way back.',
    'help.app.dark': 'Screen off',
    'help.app.sound': 'The sound plays on. Android’s notification shows what is on, with a pause button.',

    /* ---------------------------------------------------------- sidebar */
    'groups.filter.placeholder': 'Country or topic…',
    'groups.filter.genres': 'Genre or topic…',
    'groups.genres.aria': 'Genres and topics',
    'groups.all': 'All',
    'groups.all.title': 'Loads the whole list from the server',
    'kind.c': 'Categories',
    'kind.0': 'Channels',
    'kind.1': 'Movies',
    'kind.2': 'Series',
    'kind.r': 'Upcoming',

    /* ------------------------------------------------------------- list */
    'subcats.all': 'All',
    'subcats.general': 'General',
    'subcats.resize.title': 'Drag to set the height of the topic bar, double-click for the default',
    'subcats.aria': 'Topics',
    'crumbs.back': '← Back',
    'list.topics': '{n} topics',
    'list.items.one': '{n} item',
    'list.items.other': '{n} items',
    'list.episodes.one': '{n} episode',
    'list.episodes.other': '{n} episodes',
    'unit.live.one': '{n} channel',
    'unit.live.other': '{n} channels',
    'unit.movie.one': '{n} movie',
    'unit.movie.other': '{n} movies',
    'unit.series.one': '{n} series',
    'unit.series.other': '{n} series',
    'unit.generic.one': '{n} item',
    'unit.generic.other': '{n} items',
    'season': 'Season {season}',
    'history.clear': 'Clear history',
    'history.clear.confirm': 'Confirm clearing',
    'history.cleared': 'History cleared',
    'history.continue': 'Continue watching',

    /* ------------------------------------------------------------- rows */
    'row.fav.add': 'Add to favourites',
    'row.seen.mark': "Mark as watched",
    'row.seen.unmark': "Mark as unwatched",
    'row.fav.remove': 'Remove from favourites',
    'row.fav.add.named': 'Add to favourites: {title}',
    'row.fav.remove.named': 'Remove from favourites: {title}',
    'row.remove.history': 'Remove from history',
    'row.series': 'Show the series',
    'row.removed.history': '{name} removed from history',
    'row.watched': 'Watched {stamp}',
    'row.archive': '{days} d',
    'row.cat.count.title': 'Category size according to the last load',

    /* ------------------------------------------------------ empty states */
    'empty.browse': 'Browse channels',
    'empty.nohits': 'No matches',
    'empty.nohits.text': 'The search “{query}” returned nothing.',
    'programmes.nohits.text': 'No channel or programme matched “{query}” in the channels and period chosen above.',
    'programmes.showall': 'Show all {count}',
    'empty.category': 'Category is empty',
    'empty.category.text': 'The provider returns no content for this category right now. It may have been removed or emptied from the list.',
    'empty.fav': 'No favourites',
    'empty.fav.text': 'Star a channel, movie or episode with the star at the start of its row. A country or a topic can be a favourite too.',
    'empty.recent': 'History is empty',
    'empty.recent.text': 'Channels, movies and episodes you watch collect here on their own, newest first.',
    'empty.plain': 'Category is empty',
    'list.aria': 'Contents',
    'tabs.aria': 'What to browse',
    'groups.aria': 'Countries and topics',
    'guide.aria': 'Programme guide',
    'error.list': 'The list could not be loaded',
    'empty.plain.text': 'There is no content in this category.',
    'empty.noserver': 'Not connected yet',

    /* --------------------------------------------------------- loading */
    'progress.loading': 'Loading…',
    'progress.connecting': 'Connecting…',
    'progress.list': 'Loading {what}…',
    'progress.list.live': 'the channel list',
    'progress.list.movie': 'the movie list',
    'progress.list.series': 'the series list',
    'progress.reason.search': 'Search needs the whole list',
    'progress.reason.all': '“All” needs the whole list',
    'progress.reason.international': 'Telling international channels apart needs the whole list',
    'progress.group': 'Loading: {group}',
    'progress.categories': '{done}/{total} categories',
    'progress.bytes': '{received} / {total}',
    'progress.received': '{received} loaded',
    'progress.refresh': 'Refreshing lists…',
    'progress.cancelled': 'Cancelled',
    'error.connect.cancelled': 'Connecting was cancelled. Try again or check the settings.',
    'toast.refreshed': 'Lists refreshed',

    /* ------------------------------------------------------ connection */
    'error.connect.title': 'Connection failed',
    'error.connect.help': 'Troubleshooting',
    'error.connect.contact': 'Email us',
    'error.https.title': 'The provider’s server is set up incorrectly',
    'error.https': 'You entered an HTTP address, but the domain settings of {host} switched the connection to HTTPS, which does not work on the server. The fault is in the provider’s settings, not in your user name or password. Ask your provider for another address.',
    'error.https.help': 'What does this mean?',
    'error.unexpected': 'Something went wrong in the player ({message}). Try again, and reopen the player if it happens again.',
    'error.grant.title': 'Permission needed',
    'error.grant': 'Allow access: {origin}',
    'error.grant.denied': 'Access was not allowed. Press the button again and choose Allow when the browser asks.',
    'error.grant.why': 'The browser has not yet allowed YAiPlayer to reach {origin}.',
    'error.grant.all': 'Allow all addresses',
    'error.grant.all.why': 'The server sends this stream on to another address, which the player may read only with your permission. The browser does not tell the player which address it is, so the permission asked for covers every address.',
    'error.noserver': 'Not connected to a provider yet. Open Settings to connect.',
    'api.unreachable': 'The server did not answer. Check its address, port and protocol (HTTP or HTTPS) in Settings, and your internet connection. If you use a VPN, try without it. If it worked before, the provider’s server may be down: try again in a few minutes.',
    'api.rejected': 'The server did not accept this username and password. Check them in Settings; copying them from your provider’s message avoids typing mistakes.',
    'api.denied': 'The server refused access. The connection may be blocked, or the service restricted where you are. If you use a VPN, try without it or through another country. Your provider can tell you which address to use.',
    'api.status': 'The provider’s server answered with error {status}. This is on the provider’s side: try again in a few minutes.',
    'api.notxtream': 'This address does not answer as an Xtream Codes server. Check the server and the port. If your provider gave you a playlist address, paste the whole of it under Playlist address (M3U).',
    'api.authfailed': 'The server did not accept the sign-in. Check the username and password; if they are right, ask your provider whether the account is active.',
    'api.nocategories': 'The server’s answer had no category list. The address may lead to something other than an Xtream Codes server: check the server and the port.',
    'api.nostreams': 'The server’s answer had no stream list. The address may lead to something other than an Xtream Codes server: check the server and the port.',
    'api.badjson': 'The server’s answer could not be read. The address may lead to a web page rather than the provider’s server: check the server and the port.',
    'api.timeout': 'The server did not answer within {seconds} seconds. Try again; if it keeps happening, the server is overloaded or the address is wrong.',
    'api.episode': 'Episode {number}',
    'episode.code': 'S{season} E{episode}',
    'episode.place': 'Season {season}, episode {episode}',

    /* ---------------------------------------------------------- player */
    'player.idle': 'Nothing playing',
    'player.idle.text': 'Pick a channel from the list.',
    'app.notice.title': 'YAiPlayer is coming to Android too',
    'app.notice.text': 'There is an app of its own for a phone, a tablet and a television. Google puts it in the store for everyone only after at least 12 testers have been along for two weeks. Would you like to be one? Joining is free and takes a couple of minutes.',
    'app.notice.go': 'Show me how',
    'app.notice.no': 'No thanks',
    'player.idle.home': 'Carry on where you left off, or pick something from the list.',
    'player.idle.continue': 'Continue watching',
    'player.idle.forget': 'Remove “{title}” from Continue watching',
    'player.idle.forget.confirm': 'Press again to remove “{title}”',
    'player.idle.forgotten': '“{title}” removed from Continue watching',
    'player.idle.channels': 'History',
    'player.idle.picks': 'On your channels now and soon',
    'player.idle.prev': 'Previous',
    'player.idle.next': 'Next',
    'player.idle.picks.text': 'Picks from your channels’ programme guide, or carry on where you left off.',
    'picks.now': 'On now, until {time}',
    'picks.today': 'At {time}',
    'picks.why.watched': 'Watched before',
    'picks.why.reminder': 'Reminder set',
    'picks.why.favorite': 'Favourite channel',
    'picks.why.often': 'Often watched',
    'picks.play': 'Watch {channel} now',
    'picks.remind': 'Remind me when it starts',
    'picks.reminded': 'Reminder set — click to cancel it',
    'player.disconnected': 'Not connected',
    'player.mode.title': 'Playback mode',
    'player.mode.auto': 'Automatic',
    'player.quality.best': 'Best',
    'player.audio.title': 'Audio track',
    'player.subs.look': 'Subtitle look',
    'player.subs.title': 'Subtitles',
    'player.subs.off': 'No subtitles',
    'player.live': 'Live',
    'player.reload.title': 'Reload the stream',
    'player.more': 'More actions',
    'player.pip.title': 'Picture in picture',
    'player.pip.unavailable': 'Picture in picture is not available',
    'second.open': 'Side by side',
    'second.close': 'Close side by side',
    'second.sound': 'Sound from this picture',
    'second.swap': 'Swap the pictures',
    'second.none': 'There are no favourite or recently watched channels to choose from: star a channel first.',
    'second.account': 'Play through which account?',
    'second.hint': 'You can watch two channels side by side: open a channel’s ⋯ menu and choose Play alongside.',
    'second.info': 'Two channels side by side',
    'second.info.yes': 'Available',
    'second.info.no': 'Takes another account with the same provider',
    'player.copy.title': 'Copy the stream address',
    'player.copied': 'Address copied. It contains the account’s password, so share it with care.',
    'player.copyfailed': 'The address could not be copied to the clipboard.',
    'player.dropped': 'Connection lost',
    'player.retrying': 'retrying ({attempt}/{max})…',
    'player.retrying.in': 'retrying in {seconds} s ({attempt}/{max})…',
    'player.buffering': 'Buffering…',
    'player.buffering.pct': 'Buffering {pct}',
    'player.index.pct': 'Reading the file’s index {pct}',
    'player.buffered': '{seconds} s buffered',
    'player.rate': '{speed} Mbit/s',
    'player.need': 'needs {need} Mbit/s',
    'player.slow': 'Connection too slow',
    'player.waited': '{seconds} s',
    'player.probing': 'Examining the file',
    'player.probing.text': 'Reading the header from the server…',
    'player.probing.pct': 'Examining the file {pct}',
    'player.waiting': 'Playback is waiting',
    'player.failed': 'Playback failed',
    'player.nobroadcast': 'No broadcast right now',
    'player.retry': 'Try again',
    'player.next.title': 'Next episode',
    'player.next.text': '{episode} starts in {seconds} s',
    'player.next.now': 'Play now',
    'player.next.cancel': 'Cancel',
    'player.playhere': 'Play here',
    'player.elsewhere': 'Playing in another tab',
    'player.elsewhere.text': 'Another tab of this player took over the account\u2019s connection.',
    'player.copyurl': 'Copy the stream address',
    'player.silent': 'Play without sound',
    'player.nourl': 'The provider’s list gives no stream for this. Use Refresh lists to fetch the lists again, or try again later.',
    'player.nolastchannel': 'No other channel has been watched yet',
    'player.catchup': 'Catch-up {time}',
    // The tab's title is the path in words: "Channels › Finland › Sport",
    // with what is playing before it, because a tab shows only the
    // beginning of its title and a running stream is the answer to
    // "which tab is that". See updateAddress in js/app.js.
    'title.plain': 'YAiPlayer',
    'title.path': '{path} — YAiPlayer',
    'title.playing': '{name} ({path}) — YAiPlayer',
    'title.search': 'Search: {query}',
    'playback.startfailed': 'Playback could not be started. Try again, or choose something else to watch.',
    'playback.hint.copy': '{reason} Copy the stream address from the ☰ menu and open it in VLC, for example.',
    'playback.nosource': 'The stream did not start: either the provider’s server did not send it, or it is in a format that cannot be played here.',
    'playback.live.notplayed': 'The channel’s stream arrives, but its picture or sound is in a format that cannot be played here.',
    'playback.nosource.next': 'Try again, set Playback mode under the picture to TS or HLS, or open it in an external player from the ☰ menu.',
    'playback.empty': 'The provider’s server sent nothing for this title. Try again later.',
    'playback.channelfile': 'This channel sent a video file in place of its broadcast. Broadcasters do that where or when the channel is not available, most often outside their own country.',
    'playback.channelended': 'This channel’s broadcast has ended or has not begun yet. A channel made for one event sends only while the event is on.',
    'playback.servererror': 'The provider’s server answered with error {status}. Try again later.',
    'playback.channelrefused': 'The provider’s server answered the channel’s stream request with error {status}. Try again later.',
    'playback.channelunreached': 'The provider’s server did not answer the request for this channel. The channel may be off the air or the server busy: try again later, or choose another channel.',
    'playback.autoplay': 'Autoplay was blocked — press play.',
    'playback.live.rewind': 'A live channel keeps only the last {seconds} s: playing on from the earliest point there is.',
    'playback.gaveup': 'The stream stopped ({reason}) and did not recover in {max} attempts. ',
    'playback.gaveup.hint': 'Try again, or set Playback mode under the picture to TS or HLS.',
    'playback.reason.ended': 'the source ended',
    'playback.reason.buffer': 'the buffer ran dry',
    'playback.reason.frozen': 'the picture froze',
    'playback.reason.media': 'the stream’s data could not be played, error {code}',
    'playback.reason.demux': 'the stream’s data could not be read',
    'playback.reason.network': 'the connection was lost',
    'playback.reason.timeout': 'it timed out',
    'playback.reason.broke': 'the download broke {count} times in a row, last: {cause}',
    'playback.died': 'Playback stopped: {reason}.',
    'engine.native': 'native',
    'engine.remux': 'MKV remux',
    'engine.mp4': 'MP4 remux',

    /* ---------------------------------------------------------- detail */
    'info.next': 'Next',
    'info.unsupported': ' (not supported)',
    'filters.movies': 'Filter movies',
    'filters.series': 'Filter series',
    'filters.channels': 'Filter channels',
    'filters.year': 'Release year',
    'filters.genre': 'Genre',
    'filters.rating': 'Minimum rating',
    'filters.allYears': 'All years',
    'filters.allGenres': 'All genres',
    'filters.anyRating': 'Any rating',
    'filters.anyLength': 'Any length',
    'filters.length.from': 'Shortest',
    'filters.length.to': 'Longest',
    'filters.missing': 'Information missing',
    'filters.reset': 'Reset',
    'filters.favs': 'Show only favourites',
    'filters.nohits.channels': 'No favourite channels here',
    'filters.length.unknown': 'length unknown',
    'filters.nohits': 'No matching titles',
    'filters.nohits.text': 'Try fewer filters or reset your choices.',
    'poster.open': 'Enlarge cover: {title}',
    'poster.title': 'Cover: {title}',
    'info.format': 'Format',
    'info.video': 'Video',
    'info.audio': 'Audio',
    'info.plot': 'Description',
    'info.subtitles': 'Subtitles',
    'info.playback': "Playback",
    'info.playback.direct': 'Directly, without conversion',
    'info.playback.decoded': "Audio decoded by the player",
    'info.playback.silent': "Without sound",
    'info.playback.none': 'Cannot be played here',
    'info.size': "Size",
    'info.bitrate': 'Bit rate',
    'info.bitrate.value': '{n} kbit/s',
    'stats.dropped': 'Dropped frames',
    'stats.buffer': 'Buffer',
    'stats.decoding': 'Decoding',
    'stats.decoding.hardware': 'Hardware',
    'stats.decoding.software': 'Processor',
    'title.year': 'Year',
    'title.genre': 'Genre',
    'title.rating': 'Rating',
    'title.ratingSource': 'Rating supplied by your IPTV provider. The original source is unverified; this is not necessarily an IMDb rating.',
    'title.episodes': 'Episodes',
    'title.seasonsEpisodes': 'Seasons / episodes',
    'title.duration': 'Duration',
    'title.director': 'Director',
    'title.cast': 'Cast',
    'title.country': 'Country',
    'title.age': 'Age rating',
    'title.released': 'Released',
    'links.label': 'About this title on other services',
    'links.newtab': 'Opens a web page',
    'links.imdb': 'IMDb',
    'links.imdb.search': 'Search IMDb',
    'links.trailer': 'Trailer',
    'links.tmdb': "TMDb",
    'info.subs.none': 'No subtitles',
    'lang.andmore.one': '{names} and {n} more',
    'lang.andmore.other': '{names} and {n} more',
    'subs.unknown': 'Unknown language',
    'subs.forced': 'forced',
    'audio.unknown': 'Unknown language',
    'audio.commentary': 'commentary',
    'audio.described': 'audio description',
    'audio.channels.one': '{n} ch',
    'audio.channels.other': '{n} ch',

    /* ----------------------------------------------------------- guide */
    'guide.needserver': 'Connect to your provider first',
    'guide.epgon': 'Switch it on',
    'guide.epgoff': 'Programme data is switched off in Settings',
    'guide.needgroup': 'Pick a category first',
    'guide.allchannels': 'All channels',
    'guide.group.title': 'Category',
    'guide.favs.title': 'Show only your favourite channels',
    'guide.favs.nofavs': 'No channel is a favourite yet: star one in the list, and only the starred ones are shown.',
    'guide.prev.title': 'Half an hour back',
    'guide.now': 'Now',
    'guide.next.title': 'Half an hour forward',
    'guide.out.title': 'Show a longer span',
    'guide.in.title': 'Show a shorter span',
    'guide.close': 'Back to channels',
    'guide.loading': 'Loading…',
    'guide.noepg': 'No programme data',
    'guide.noepg.channel': 'There is no programme data for this channel.',
    'guide.watch': 'Go to channel',
    'guide.gotochannel': 'Go to channel',
    'cover.new': "New",
    'cover.new.title': "Added by the provider in the last two weeks",
    'cover.watched': "Watched",
    'title.original': "Original title",
    'links.person': "Find {name} on IMDb",
    'info.related.versions': "Other versions",
    'info.related.parts': "In the same series",
    'info.related.similar': "Similar",
    'guide.upnext': 'Coming up',
    'guide.watch.recording': 'Watch catch-up',
    'guide.norecording': 'This programme has no catch-up, so the button plays the channel live',
    'guide.starts': '{title} starts at {time}',
    'guide.remind': 'Remind me',
    'guide.remind.cancel': 'Cancel reminder',
    'guide.remind.set': 'You will be reminded of {title} a minute before {time}, while the player is open',
    'guide.remind.set.notify': 'You will be reminded of {title} a minute before {time}',
    'guide.remind.soon': '{title} starts at {time} on {channel}',
    'guide.remind.started': '{title} has started on {channel}',
    'guide.startsin': 'starts {when}',
    'guide.minutes': 'in {minutes} min',
    'guide.at': 'at {time}',
    'guide.ended': 'ended',
    'guide.catchup': 'Catch-up {days} d',
    'guide.catchup.title': 'Catch-up from the past {days} days',

    /* ------------------------------------------------------ favourites */
    'fav.added': '{name} added to favourites',
    'fav.removed': '{name} removed from favourites',
    'fav.series.add': 'Add series to favourites',
    'fav.series.remove': 'Remove series from favourites',

    /* ------------------------------------------------- external player */
    'ext.title': 'Open in an external player',
    'ext.title.vlc': 'Open in VLC',
    'ext.nothing': 'There is no playback to hand over',
    'ext.handed': 'Handed to an external player',
    'ext.handed.title.vlc': 'Handed to VLC',
    'ext.confirm': 'Open in an external player?',
    'ext.confirm.text': 'Playback stops here and a playlist file is saved to your downloads. It carries the server address, your username and your password in clear text, and stays there until you delete it.',
    'ext.handed.text': 'The playlist was downloaded — open it from the browser downloads. It carries your credentials, so delete it once you are done with it.',
    'ext.confirm.vlc': 'Playback stops here and continues in VLC. Without VLC, Google Play opens at its page.',
    'ext.confirm.vlc.ios': 'Playback stops here and continues in VLC. Without VLC, the App Store opens at its page.',
    'ext.handed.vlc': 'Playback moved to VLC. Come back here to watch in YAiPlayer again.',
    'ext.continue': 'Continue in YAiPlayer',

    /* ------------------------------------------------------- Chromecast */
    'cast.title': 'Cast to a Chromecast',
    'cast.nothing': 'There is no playback to cast',
    'cast.loading': 'Wait for playback to start',
    'cast.nodevice': 'No Chromecast was found on this network',
    'cast.playing': 'Chromecast',
    'cast.tab': 'Cast the tab from the browser\u2019s menu',
    'cast.tab.text': 'A Chromecast cannot take this stream directly. Cast the whole tab instead: choose Cast\u2026 from the browser\u2019s own menu, then press f — with the picture full screen, the browser sends it as it is, without re-encoding.',
    'cast.fullscreen': 'Full screen',
    'cast.close': 'Close',
    'cast.on': 'Playing on {device}',
    'cast.on.text': 'This device is the remote control.',
    'cast.controls': 'Remote control',
    'cast.stop': 'Stop casting',
    'cast.cannot': 'A Chromecast cannot play this, so it plays here.',
    'cast.failed': 'The Chromecast could not play this, so it plays here.',
    'ios.localnetwork': 'YAiPlayer reaches a provider on your own network and looks for Chromecast devices when you cast.',
    'ios.failed': 'YAiPlayer could not start. Try again, and restart the device if it happens again.',
    'ios.offer': 'Live channels, the programme guide, films and series from your own IPTV, on the iPhone, the iPad and a Chromecast.',
    'ios.offer.note': 'YAiPlayer is a player and includes no channels. You need an IPTV subscription or a playlist of your own.',
    'ios.offer.failed': 'The App Store did not answer. Check your connection and try again.',
    'safari.on': 'YAiPlayer is on in Safari. Press its button in Safari’s toolbar to open the player.',
    'safari.off': 'Turn on YAiPlayer in Safari’s settings, under Extensions. Then press its button in Safari’s toolbar to open the player.',
    'safari.open': 'Open Safari’s settings',
    'safari.quit': 'Quit YAiPlayer',

    /* --------------------------------------------------------- settings */
    'setup.title': 'Settings',
    'setup.save': 'Save',
    'setup.saving': 'Saving…',
    'setup.saved': 'Settings saved',
    'setup.pending': 'Unsaved changes',
    'setup.unchanged': 'Changes are applied when you save.',
    // The account section is the one place where a button acts at once, so
    // the line that promises otherwise must not stand there unqualified.
    'setup.account.immediate': 'Changes apply when you save, except sync.',
    'setup.reconnect': 'Saving connection changes reloads the lists.',
    'setup.failed': 'Could not save. Your changes are still here. Try again.',
    'setup.port.bad': 'The port is a number from 1 to 65535.',
    'setup.incomplete': 'An Xtream Codes server needs the server, username and password. A playlist that needs no sign-in goes under Playlist address (M3U).',
    'setup.discard.question': 'Discard unsaved changes?',
    'setup.discard': 'Discard changes',
    'setup.keep': 'Keep editing',
    'setup.subs.intro': 'The preview scales to fit. Playback uses your selected text size.',
    'setup.subs.preview': 'Live preview',
    'setup.connection.intro': 'Your provider’s address and credentials.',
    // The first run explains what the app is asking for and where it comes
    // from: the dialog opens before there is anything else on screen to
    // explain it, and a viewer who has just installed a player does not
    // necessarily know what "Xtream Codes" is.
    'setup.first.intro': 'YAiPlayer plays an IPTV subscription you already have — it comes with no channels of its own. Your provider gives you either one long subscription address to paste, or a server address, port, username and password to enter separately.',
    'setup.help': 'Where to find these details',
    'setup.password.show': 'Show the password',
    'setup.password.hide': 'Hide the password',
    'setup.maintenance': 'Manage stored data',
    'setup.maintenance.pending': 'Save or discard your changes before managing stored data.',
    'setup.welcome': 'Welcome',
    'setup.welcome.text': 'YAiPlayer plays the IPTV subscription you already have. Connect it to see your channels.',
    'setup.source': 'Connection',
    'setup.source.xtream': 'Server and credentials (Xtream Codes)',
    'setup.source.m3u': 'Playlist address (M3U)',
    'setup.scheme': 'Protocol',
    'setup.security': 'Use HTTPS when your provider supports it. With HTTP, your username, password and viewing requests travel without encryption and can be read or changed by others on the network.',
    'setup.host': 'Server',
    'setup.port': 'Port',
    'setup.username': 'Username',
    'setup.password': 'Password',
    'setup.m3u.label': 'Subscription or playlist address',
    'setup.m3u.bad': 'Enter a full HTTP or HTTPS address.',
    'setup.m3u.file': 'Choose a file…',
    'setup.m3u.file.chosen': 'Playlist file: {name}',
    'setup.language': 'Language',
    'setup.channelsort': 'Channel order',
    'setup.channelsort.az': 'Name (A–Z)',
    'setup.channelsort.za': 'Name (Z–A)',
    'setup.channelsort.num': 'Channel number',
    'setup.moviesort': 'Movie order',
    'setup.seriessort': 'Series order',
    'setup.historysort': 'History order',
    'order.newest': 'Year (newest first)',
    'order.oldest': 'Year (oldest first)',
    'order.rating': 'Rating (highest first)',
    'order.watched': 'Recently watched first',
    'setup.subs.style': 'Style',
    'setup.subs.size': 'Size',
    'setup.subs.sample': 'We should head north\nbefore the storm closes the road.',
    'subs.style.shadow': 'Shadow',
    'subs.style.outline': 'Outline',
    'subs.style.yellow': 'Yellow',
    'subs.style.box': 'Box',
    'subs.style.contrast': 'High contrast',
    'setup.epg': 'Fetch programme data automatically',
    'setup.notify': 'Show reminders as notifications',
    'setup.notify.denied': 'Notifications are turned off for YAiPlayer in the device’s settings.',
    'setup.notify.open': 'Open Settings',
    'setup.resume': 'Remember where movies and episodes were left',
    'setup.autonext': 'Play the next episode when one ends',
    'setup.tech': 'Show technical details of movies and episodes',
    'setup.shownew': 'Mark titles added in the last two weeks as new',
    'setup.home.picks': 'Show “On your channels now and soon”',
    'setup.home.continue': 'Show “Continue watching”',
    'setup.home.recent': 'Show “History”',
    'setup.home.hint': 'The sections of the player’s own page, shown when nothing is playing.',
    'setup.group.look': 'Language and appearance',
    'setup.group.home': 'Start page',
    'setup.group.watching': 'Movies and series',
    'setup.group.trouble': 'Troubleshooting',
    'setup.group.subscription': 'Subscription',
    'setup.stats': 'Show stream statistics over the picture',
    'setup.language.auto': 'Automatic ({name})',
    'picker.filter': 'Filter…',
    'countries.toggle': 'Select all',
    'countries.toggle.shown': 'Select all shown',
    'favs.title': 'Favourites',
    'favs.sort': "Favourites order",
    'favs.sort.added': 'Recently added first',
    'setup.subs.lift': 'Height',
    'guide.earlier': 'Earlier',
    'guide.earlier.label': 'Earlier catch-up days',
    'setup.theme': 'Appearance',
    'setup.theme.dark': 'Dark',
    'setup.theme.light': 'Light',
    'setup.theme.auto': 'Automatic ({example})',
    'setup.clock': 'Clock',
    'setup.clock.auto': 'Automatic ({example})',
    'setup.clock.24': '24-hour ({example})',
    'setup.clock.12': '12-hour ({example})',
    'help.key.menu': 'Open a channel’s menu: hide it',
    'subs.size.now': 'Subtitle size {size}',
    'help.key.subsize': 'Subtitles larger or smaller',
    'brand.home': 'YAiPlayer, to the start page',
    'brand.home.title': 'Start page — stops what is playing',
    'row.menu': 'More actions',
    'row.second': 'Play alongside',
    'row.hide': 'Hide channel',
    'row.hidden': '{name} hidden',
    'row.undo': 'Undo',
    'hidden.title': 'Hidden',
    'hidden.none': 'Nothing is hidden.',
    'hidden.all': 'Show all again',
    'hidden.done': 'Done',
    'hidden.show': 'Show again',
    'hidden.show.name': 'Show {name} again',
    'hidden.channel': 'Channel',
    'hidden.category': 'Category',
    'hidden.gone': 'A channel no longer in the list',
    'hidden.loading': 'Loading the hidden channels',
    'hidden.count': 'Hidden ({n})',
    'countries.title': "Filter countries",
    'countries.help': 'The rest are left out of the lists, the search and the guide; favourites and history stay as they are. You can change this at any time.',
    'countries.filter': 'Country…',
    'countries.suggested': 'Suggested',
    'countries.chosen.one': '{n}/{total} chosen',
    'countries.chosen.other': '{n}/{total} chosen',
    'countries.all': 'All countries are shown',
    'countries.button': "Filter countries",
    'categories.button': "Filter categories",
    'categories.button.chosen': 'Categories: {n}/{total}',
    'categories.title': "Filter categories",
    'categories.help': 'The rest are left out of the sidebar, the lists and the search; favourites and history stay as they are. You can change this at any time.',
    'categories.filter': 'Category…',
    'categories.unnamed': 'Unnamed category',
    'categories.all': 'All categories are shown',
    'countries.mode': "Show",
    'countries.mode.all': "All countries",
    'countries.mode.favorites': "Favourite countries only",
    'countries.mode.chosen': "Countries I choose",
    'countries.mode.nofavs': 'No country is a favourite yet: star one in the sidebar, and only your favourites are shown.',
    'categories.mode.all': "All categories",
    'categories.mode.favorites': "Favourite categories only",
    'categories.mode.chosen': "Categories I choose",
    'categories.mode.nofavs': 'No category is a favourite yet: star one in the sidebar, and only your favourites are shown.',
    'countries.button.favorites': "Countries: favourites",
    'categories.button.favorites': "Categories: favourites",
    'countries.button.chosen.one': 'Countries: {n}/{total}',
    'countries.button.chosen.other': 'Countries: {n}/{total}',
    'countries.setup.hint': 'Only the countries you watch in the lists, the search and the guide.',
    'picker.none': 'Nothing matches',
    'setup.international': 'Show international channels in each country’s list',
    'setup.international.hint': 'Channels found in four or more countries’ lists, such as CNN, Discovery and Stingray. Each country’s main channels always stay.',
    'setup.hideadult': 'Hide adult content (18+)',
    'setup.stats.hint': 'Resolution, bit rate and the engine playing the stream, in the corner of the picture. For working out why a stream stutters.',
    'setup.statsdetails': 'Show codecs, frame rate, dropped frames and buffer too',
    'setup.record': 'Enable recording',
    'setup.record.hint': 'A Record button in the player and in the guide. Recordings stay in the player until you save them as files.',
    'setup.recformat': 'Recording format',
    'setup.recformat.source': 'As broadcast (largest file)',
    'setup.recformat.mp4': 'MP4 without re-encoding',
    'setup.recformat.mp4.hint': 'The picture and the sound go into an MP4 file as they were broadcast. Nothing is encoded again, so nothing is lost and it takes hardly any processing power, and an MP4 opens in more devices and programs than a TS file. Subtitles sent as pictures are not kept. A channel an MP4 cannot hold is kept as broadcast.',
    'setup.recformat.hint': 'A compressed recording takes about half the space or less, and its picture loses a little. Compressing takes processing power; on a slow device it goes on after the programme has ended. The compressing runs a little behind the programme, so the recording is ready a moment after it ends. Subtitles sent as pictures are not kept. A picture that cannot be compressed here is kept as broadcast.',
    'setup.recformat.hdr': 'In this app an HDR picture is compressed to ordinary colours (SDR). Recorded as broadcast it keeps its HDR.',
    'setup.recquality': 'Picture quality',
    'setup.recquality.high': 'High',
    'setup.recquality.medium': 'Medium',
    'setup.recquality.low': 'Low (smallest file)',
    'setup.recname': 'Add to the name of the saved file',
    'setup.recname.codecs': 'Codecs',
    'setup.recname.size': 'Resolution',
    'setup.recname.fps': 'Frame rate',
    'setup.recname.example': 'Example',
    'setup.recname.programme': 'Programme',
    'rec.consent.title': 'Record only what you have the right to',
    'rec.consent.text': 'A recording is a copy you keep. Record only programmes you have the right to watch, such as those of your own subscription, and for your own use.',
    'rec.consent.text2': 'Copying from a service that is not lawful is not allowed even for yourself, and sharing recordings with others is not allowed.',
    'rec.consent.ok': 'I understand, turn it on',
    'setup.clear': 'Clear cache',
    'setup.cleared': 'Cache cleared',
    'setup.reset': 'Reset everything',
    'setup.reset.confirm': 'Confirm: delete everything',
    'setup.reset.failed': 'Not everything could be deleted. Reopen the player and try again.',
    'modal.close': 'Close',
    'progress.cancel': 'Cancel',
    'setup.connect': 'Connect',
    'setup.nogrant': 'The browser was not allowed to reach this server, so the connection cannot work. Press {button} again and choose Allow.',
    'setup.grant.note': 'Next, your browser asks to let YAiPlayer reach this server. Choose Allow: it is needed for the lists and the streams, and covers this server only.',
    'setup.name': 'Name',
    'setup.name.placeholder': 'e.g. Provider name',
    'setup.epgurl': 'Programme guide address (XMLTV)',
    'setup.epgurl.hint': 'Leave it empty when the playlist names its own guide.',
    'setup.epgurl.bad': 'The programme guide address must be a full HTTP or HTTPS address.',
    'setup.moviesurl': 'Movie list address',
    'setup.moviesurl.hint': 'Only when your provider gives its movies at an address of their own, as an M3U playlist or a JSON list.',
    'setup.moviesurl.bad': 'The movie list address must be a full HTTP or HTTPS address.',
    'setup.advanced': 'Advanced settings',
    'setup.useragent': 'User-Agent',
    'setup.useragent.hint': 'Only when your provider asks for a certain User-Agent. It is sent with everything asked of your provider; otherwise leave it empty. With one set, streams cannot be sent to a Chromecast.',
    'setup.useragent.bad': 'The User-Agent can hold only plain letters, digits and punctuation, without accents.',
    'progress.playlist': 'Loading the playlist…',
    'm3u.denied': 'The playlist’s server refused it (HTTP {status}). Check the address.',
    'm3u.badgzip': 'The playlist arrived compressed and could not be unpacked; the download may have been cut. Try again.',
    'm3u.movies.failed': 'The movie list could not be loaded, so its movies are missing for now. Check its address: Settings › Connection.',
    'm3u.skipped': 'Left out of the playlist, because this player cannot play their kind of stream ({kinds}): {count}.',
    'm3u.skipped.all': 'Every address in the playlist is of a kind this player cannot play ({kinds}).',
    'm3u.notplaylist': 'The address did not return an M3U playlist. Check that the whole address was pasted, from http to the end.',
    'm3u.file.again': 'The playlist file {name} is not stored here. Choose it again in Settings.',
    'm3u.file.toolarge': 'The playlist file is too large to store here.',
    'm3u.empty': 'The playlist is empty.',
    'm3u.nogroup': 'Other',
    'playback.notplayed': 'The provider’s server answers, but the file did not play here. Try again, or open it in an external player.',
    'remux.gap': 'The provider’s copy of this file has empty parts, so the picture skips over them. The first came at {time}.',
    'remux.gap.again': 'Skipped {seconds} s that are empty in the provider’s file.',
    'm3u.guide.access': 'The playlist’s programme guide is on {host}, which the player has no access to yet.',
    'm3u.xtream.offer': 'This playlist comes from the Xtream Codes server {host}. Connected to the server, its films and series have their categories, covers and programme guide.',
    'm3u.xtream.use': 'Connect as Xtream Codes',
    'm3u.instead': 'The server has no Xtream Codes interface, so its playlist (M3U) was connected instead.',
    'accounts.title': 'Accounts',
    'accounts.add': 'Add account',
    'accounts.new': 'New account',
    'accounts.new.hint': 'Fill in its details below',
    'accounts.exists': 'This account is already in the list.',
    'accounts.saved': '{name} saved',
    'accounts.current': 'In use',
    'accounts.use': 'Switch',
    'accounts.remove': 'Remove',
    'accounts.remove.confirm': 'Remove for good?',
    'accounts.removed': '{name} removed, with its favourites and history',
    'accounts.switched': 'Switched to {name}',
    'accounts.kind.xtream': 'Xtream Codes',
    'accounts.kind.m3u': 'M3U playlist',
    'accounts.kind.stalker': 'Stalker portal',
    'setup.source.stalker': 'Stalker portal (MAC address)',
    'setup.stalker.url': 'Portal address',
    'setup.stalker.url.hint': 'The address your provider gave for a MAG box, often ending in /c/.',
    'setup.stalker.mac': 'MAC address',
    'setup.stalker.mac.hint': 'The MAC address registered to your own subscription. Someone else’s, or one from a shared list, may not be used.',
    'stalker.badurl': 'Enter the portal address, for example http://example.tv:8080/c/.',
    'stalker.badmac': 'Enter the MAC address in the form 00:1A:79:12:34:56.',
    'stalker.noportal': 'No Stalker portal answered at this address. Check the address your provider gave.',
    'stalker.rejected': 'The portal did not accept this MAC address. Check that it is the one registered with your provider.',
    'stalker.nolink': 'The portal gave no address for this stream. Try again, or choose something else to watch.',
    'rec.title': 'Recordings',
    'rec.start': 'Record',
    'rec.start.title': 'Record this channel to the end of the programme on now',
    'rec.stop': 'Stop recording',
    'rec.stop.title': 'Stop recording “{title}”',
    'rec.record': 'Record',
    'rec.cancel': 'Cancel recording',
    'rec.started': 'Recording “{title}” until {time}',
    'rec.started.open': 'Recording “{title}”. Stop it when you like.',
    'rec.stopped': 'Recording of “{title}” stopped and saved',
    'rec.cancelled': 'Recording of “{title}” cancelled',
    'rec.scheduled': '“{title}” will be recorded at {time}, while YAiPlayer is open.',
    'rec.empty': 'No recordings yet',
    'rec.total': 'Recordings take {size} in all.',
    'rec.now': 'Recording now',
    'rec.play': 'Play',
    // The Android app's words outside the page (android/strings.mjs): a
    // notification channel's name and the playback notification's button.
    'app.reminders': 'Reminders',
    'app.pause': 'Pause',
    'app.save.failed': 'Could not save {name}',
    'rec.save': 'Save as a file',
    'rec.delete': 'Delete',
    'rec.delete.confirm': 'Delete for good?',
    'rec.deleted': '“{title}” deleted',
    'rec.state.planned': 'Planned',
    'rec.state.recording': 'Recording…',
    'rec.state.partial': 'Incomplete',
    'rec.state.failed': 'Failed',
    'rec.compressing': 'Compressing, {percent} %',
    'rec.compress': 'Compress',
    'rec.kept': 'Not compressed: this picture cannot be compressed here',
    'rec.packing': 'Making the MP4, {percent} %',
    'rec.pack': 'Make MP4',
    'rec.kept.mp4': 'Kept as broadcast: an MP4 cannot hold this channel',
    'rec.reason.quota': 'the disk is full',
    'rec.reason.missed': 'YAiPlayer was not open when it began',
    'rec.reason.closed': 'the player was closed',
    'rec.reason.account': 'the account is no longer here',
    'rec.missing': 'The recording could not be read from the disk.',
    'rec.recorded': 'recorded {time}',
    'rec.connection': 'A recording is using this account’s only connection, so another channel may not play until it stops.',
    'account.channels': 'Channels',
    'account.movies': 'Movies',
    'account.series': 'Series',
    'account.guide': 'Programme guide',
    'account.read': 'Playlist read',
    'sync.title': 'Sync between computers',
    'sync.enable': 'Sync accounts, favourites, history and settings',
    'sync.passwords': 'Include passwords',
    'sync.hint': 'Carried by your browser’s own sync to the computers signed in to the same browser account. Nothing goes to YAiPlayer.',
    'sync.status.at': 'Last synced {time}.',
    'sync.status.waiting': 'Waiting for the first sync…',
    'sync.status.quota': 'The browser’s sync storage is full, so the latest changes were not synced.',
    'sync.status.error': 'Sync failed ({message}). It is tried again the next time the player opens.',
    'sync.password.needed': '{name} came from another computer without its password. Enter it to connect.',
    'setup.title.connect': 'Connect to your provider',
    'setup.sections': 'Settings sections',
    'setup.tab.general': 'Viewing',
    'setup.tab.playback': 'Playback',
    'setup.tab.subs': 'Subtitles',
    'setup.tab.connection': 'Connection',
    'setup.tab.account': 'Account & data',
    'setup.account.none': 'Not connected yet. The account\u2019s details appear here once the connection is made.',
    'update.ready': 'YAiPlayer {version} is ready. Updating reloads the player where you are.',
    'update.now': 'Update now',
    'update.install': 'Update to {version}',
    'setup.clear.desc': 'Categories, lists, covers and programme data are fetched again. Favourites and history stay.',
    'setup.reset.desc': 'Credentials, settings, favourites, history and the cache all go. This cannot be undone.',
    // What the account itself says is wrong. Two answers a stream's own
    // error can never give, and the two commonest ones there are.
    'account.expired': 'The subscription ran out on {date}.',
    'account.inactive': 'The provider reports this account as {status}. Ask your provider about it.',
    'account.busy': 'Connections in use ({active}/{max}): another device may be watching.',
    'account.busy.waited': 'Connections in use ({active}/{max}): another device is watching.',
    'account.othertab': 'This player is playing in another tab, which holds the account\u2019s connection ({active}/{max}).',
    'account.releasing.title': 'Waiting for the connection',
    'account.releasing': 'The server still counts the stream that was just closed ({active}/{max}). Playback starts as soon as it lets go.',
    // Another tab of the player saved another account; this one keeps its own.
    'account.elsewhere': 'Another tab switched to the account “{name}”. This tab stays with its own account.',
    'account.elsewhere.follow': 'Switch here too',
    // A new address for the same user name: the lists kept under the old one.
    'setup.lists.left': 'Favourites and history stayed with the old address, {host}.',
    'setup.lists.bring': 'Bring them here',
    'setup.lists.brought': 'Favourites and history brought over',
    'account.title': 'Account:',
    'account.trial': ' (trial)',
    'account.connections.label': 'Simultaneous connections',
    'account.valid.label': 'Valid until',
    'account.cache': 'Cache',
    'account.none': 'none',

    /* ------------------------------------------------------------ file */
    'probe.unread': 'The header could not be read: {error}',
    'probe.empty': 'The server answered with nothing to play.',
    'probe.unavailable': 'The server answered with error {status}.',
    'probe.untested': 'The file has not been examined.',
    'probe.mp4': 'MP4 — played directly.',
    'probe.mpegts': 'MPEG-TS — mpegts.js.',
    'probe.container': 'The container {container} is not supported here.',
    'probe.truncated': 'The track data did not fit in the header.',
    'probe.video': 'The video codec {codec} cannot be decoded here.',
    'probe.noaudio': 'The file has no audio track.',
    'probe.decoded': 'MKV: {video} + {audio} — the audio is decoded in the player.',
    'probe.silent': 'The audio track is {codec}, which cannot be decoded here. The picture would play, the sound would not.',
    'probe.noencoder': 'The audio track is {codec}: the player can decode it, but there is no encoder here to play the result with. The picture would play, the sound would not.',
    'probe.remux': 'MKV: {video} + {audio} — the content could be played here, but the container is not unpacked.',
    'probe.unknowncodec': 'unknown',
    'probe.badge.silent': 'NO SOUND',
    'probe.badge.none': 'NOT SUPPORTED',
    'remux.noaudio': 'The audio track could not be decoded, so the picture plays without sound.',
    'remux.audiostopped': 'Audio decoding stopped; the picture continues without sound.',
    'remux.audioswitchfailed': 'The audio track could not be changed; the picture continues without sound.',
    'remux.truncated': 'The file is incomplete on the server: there is intact picture up to {time}.',
    'remux.nocues': 'This file has no seek table: seeking downloads the file up to that point, which takes a while.',
    'remux.cuesfailed': 'The seek table could not be read just now: this seek downloads the file up to that point, which takes a while. The next seek tries the table again.',

    /* ------------------------------------------------------------- time */
    'day.today': 'Today',
    'day.yesterday': 'Yesterday',
    'day.earlier': 'Earlier',
    'day.short.today': 'today',
    'day.short.tomorrow': 'tomorrow',
    'day.short.yesterday': 'yesterday',
    'size.kb': '{n} kB',
    'size.mb': '{n} MB',
    'size.gb': "{n} GB",
    'size.rate': '{amount}/s',
    'duration.hm': '{h} h {m} min',
    'duration.compact.hm': '{h}h {m} min',
    'duration.compact.h': '{h}h',
    'duration.h': '{h} h',
    'duration.m': '{m} min',
  },

};

// Each language's module, named in full: the add-on linter AMO's reviewers
// read flags an import() whose address is built, so the table spells them
// out (dev/unitcheck.mjs checks it against LANGUAGES and js/locales/).
export const LOCALES = {
  ru: () => import('./locales/ru.js'), de: () => import('./locales/de.js'), uk: () => import('./locales/uk.js'),
};

let current = DEFAULT_LANGUAGE;

/**
 * Brings a language's dictionary in, if it is one of the modules. Called
 * before setLanguage; a language that fails to load leaves English.
 */
export async function loadLanguage(lang) {
  if (STRINGS[lang] || !Object.hasOwn(LOCALES, lang)) return;
  try {
    STRINGS[lang] = (await LOCALES[lang]()).default;
  } catch (err) {
    console.warn('[iptv] language not loaded:', lang, err);
  }
}

const LANG_ATTR = { sr: 'sr-Latn', pt: 'pt-BR' };

export function setLanguage(lang) {
  current = STRINGS[lang] ? lang : DEFAULT_LANGUAGE;
  // The dev checks load this module in Node, where there is no document.
  // The page's lang names the script and the variety where the bare code
  // would mislead a screen reader or a hyphenator: Serbian here is Latin.
  if (typeof document !== 'undefined') document.documentElement.lang = LANG_ATTR[current] || current;
  return current;
}

export function language() { return current; }

/** The keys one dictionary holds. dev/unitcheck.mjs proves with it that
 *  the languages stay in step; the app itself has no use for it. */
export const keysOf = (lang) => Object.keys(STRINGS[lang] || {});
// Times, dates and numbers are written the way the viewer's country writes
// them in the interface's language, where that pair has conventions of its
// own: English in Finland (en-FI) says 0.20 and 12 345,6, Swedish there
// (sv-FI) 0.20 and 5.11.2026, English in the United States 11/5/26. The
// language alone used to decide, so Swedish in Helsinki read as in
// Stockholm. A pair Intl has nothing for (Finnish in Sweden, English in
// Brazil) is the language's own tag above. The country is the viewer's,
// from viewerRegion() in js/config.js.
let region = null;
const regionalTags = new Map();
export function setRegion(code) { region = code || null; }

/**
 * The Intl tag of a language in a country, or the language's own.
 * @param {string} lang
 * @param {string|null} [country] ISO 3166 code
 */
export function regionalTag(lang, country = region) {
  const base = LOCALE_TAG[lang] || LOCALE_TAG[DEFAULT_LANGUAGE];
  if (!country) return base;
  const key = `${base}|${country}`;
  if (!regionalTags.has(key)) {
    let tag = base;
    try {
      const own = new Intl.Locale(base, { region: country }).toString();
      if (new Intl.DateTimeFormat(own).resolvedOptions().locale === own) tag = own;
    } catch { /* not a region Intl knows */ }
    regionalTags.set(key, tag);
  }
  return regionalTags.get(key);
}

export function localeTag() { return regionalTag(current); }

/**
 * The translation for a key.
 *
 * The plural is chosen by params.count when the key has plural forms:
 * t('unit.live', { count: 1 }) → "1 channel". The forms are the language's
 * own, by Intl.PluralRules — Polish says 1 kanał, 2 kanały, 5 kanałów — and
 * a dictionary that has only .one and .other gets one of those two.
 */
const pluralRules = new Map();
function pluralForms(count) {
  let rules = pluralRules.get(current);
  if (!rules) pluralRules.set(current, rules = new Intl.PluralRules(localeTag()));
  return [rules.select(count), count === 1 ? 'one' : 'other'];
}

/*
 * Pseudo-localisation, for finding text that does not fit before a
 * translator does. Opened as player.html?pseudo=1, every string t() gives
 * comes back with its letters accented (Ĥéļļö) and about 40 % longer, in
 * brackets, so that a label cut at its end shows a missing "]" and one cut
 * at the top or bottom loses its accents. German and Finnish run 30–40 %
 * longer than English, which is where the figure comes from; the padding
 * has spaces in it, as real words do, so that text that may wrap still
 * wraps. Placeholders ({name}) are kept as they are, and so is what they
 * are filled with: channel names are the provider's, not ours.
 * dev/playcheck.mjs's pseudo scenario opens the main views this way and
 * lists every box the text overflows.
 *
 * Without the parameter nothing changes. As with ?testnow= (js/testclock.js),
 * the parameter can only come from someone at the browser's own controls:
 * no web page can open the extension's pages.
 */
const ACCENTED = Object.fromEntries([...'abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ']
  .map((c, i) => [c, [...'äƀçðéƒĝĥîĵķļɱñöþǫŕšţûṽŵẋýžÅƁÇÐÉƑĜĤÎĴĶĻṀÑÖÞǪŔŠŢÛṼŴẊÝŽ'][i]]));
const PADDING = 'ļöŕéɱ îþšûɱ ðöļöŕ šîţ äɱéţ çöñšéçţéţûŕ äðîþîšçîñĝ éļîţ';
export const PSEUDO_GROWTH = 0.4;

/** A string as pseudo-localisation shows it; placeholders untouched. */
export function pseudoText(text) {
  const parts = String(text).split(/(\{\w+\})/);
  const own = parts.filter((part, i) => i % 2 === 0).join('');
  // Symbols alone (‹, −, ✕) are not words a translation would lengthen.
  if (!/[A-Za-z]/.test(own)) return text;
  const mapped = parts.map((part, i) => (i % 2 ? part : part.replace(/[A-Za-z]/g, (c) => ACCENTED[c]))).join('');
  // The brackets count towards the growth; the rest is padding.
  const extra = Math.max(0, Math.round(own.length * PSEUDO_GROWTH) - 2);
  // One letter more lengthens the last word; more is words of their own.
  const pad = extra === 0 ? '' : extra === 1 ? PADDING[0]
    : ` ${PADDING.repeat(Math.ceil(extra / PADDING.length)).slice(0, extra - 1).trimEnd()}`;
  return `[${mapped}${pad}]`;
}

const PSEUDO = typeof location !== 'undefined' && new URLSearchParams(location.search).get('pseudo') === '1';

export function t(key, params) {
  const dict = STRINGS[current];
  let resolved = key;
  if (params && typeof params.count === 'number') {
    const forms = pluralForms(params.count).map((form) => `${key}.${form}`);
    resolved = forms.find((plural) => dict[plural] != null)
      ?? forms.find((plural) => STRINGS[DEFAULT_LANGUAGE][plural] != null) ?? key;
  }
  let text = dict[resolved] ?? STRINGS[DEFAULT_LANGUAGE][resolved];
  if (text == null) return key;
  if (PSEUDO) text = pseudoText(text);
  if (!params) return text;
  return text.replace(/\{(\w+)\}/g, (whole, name) => (params[name] != null ? String(params[name]) : whole));
}

/**
 * The static texts from the HTML. Called once at start-up and again when
 * the language changes — dynamic views take care of themselves by
 * repainting, but nothing else touches text written into the markup.
 */
export function applyStatic(root = document) {
  /** @type {(selector: string) => NodeListOf<HTMLInputElement>} */
  const all = (selector) => root.querySelectorAll(selector);
  for (const node of all('[data-i18n]')) node.textContent = t(node.dataset.i18n);
  for (const node of all('[data-i18n-title]')) {
    node.title = t(node.dataset.i18nTitle);
    // A button that shows a symbol rather than a word — ↻, ‹, − — has no
    // name a screen reader could say; the title is that name.
    if (node.tagName === 'BUTTON' && !/\p{L}/u.test(node.textContent)) node.setAttribute('aria-label', node.title);
  }
  for (const node of all('[data-i18n-placeholder]')) node.placeholder = t(node.dataset.i18nPlaceholder);
  for (const node of all('[data-i18n-label]')) node.setAttribute('aria-label', t(node.dataset.i18nLabel));
}
