// @ts-check
// A provider's name as the player shows it.
//
// Lists are written to be noticed, not read: "SE: SVT 1 ᴴᴰ ◉", "8K FILMS
// ⁸ᴷ ⁴³²⁰ᵖ", "CHRISTIAN MOVIES". In one long list four names in five
// were capitals throughout and a third carried letters set as
// superscripts. Shown as they come, every provider gives the player a
// different face, and most of them a loud one.
//
// Three things are done to a name before it is shown, and nothing to the
// name itself: an item is still found, kept and searched by what the
// provider wrote.
//
// - Superscripts and small capitals are a second, quieter line the provider
//   had no other way to write: the picture's quality ("ᴴᴰ", "ᴿᴬᵂ ⁶⁰ᶠᵖˢ",
//   "ᴰᴼᴸᴮʸ ᴬᵁᴰᴵᴼ"). They are taken out of the name and kept as its tags, in
//   ordinary letters: a row sets them after the name in its own quiet
//   style, a single line of text ends with them.
// - Ornaments ("◉", "⚽", "▶") say nothing and go.
// - A name in capitals throughout is set as a name is written. Which
//   words stay capitals cannot be known, only guessed well; the guess was
//   tuned on that list's words of three letters or fewer, some sixteen hundred of them.
//   Keeping every such word in capitals is right for "BBC", "RTL" and
//   "PPV" and wrong for "THE", "NOW", "SKY" and "FOX" (several thousand
//   rows); lowering them all is the opposite mistake. So a short word
//   stays in capitals unless it is one of the common words listed below,
//   and a longer one is lowered unless it has no vowel ("CNBC", "HGTV") or
//   is a known abbreviation ("ESPN", "UEFA"). A name with any lower case
//   in it is left alone: someone already chose its capitals.

// Modifier letters and superscript digits (ᴴᴰ ⁴ᴷ ʰᵉᵛᶜ ⱽ ⁽ ⁾), and the small
// capitals providers use the same way (ᴅ ɪ ꜰ).
const RAISED = '\\u00b2\\u00b3\\u00b9\\u02b0-\\u02b8\\u02e0-\\u02e4\\u1d00-\\u1dbf\\u2070-\\u209f\\u2c7c\\u2c7d\\ua730\\ua731\\u026a\\u028f\\u0280\\u0274\\u029f\\u0262\\u0299\\u029c';
// A run of them, with the slash or the spaces that join two ("ᴴᴰ/ᴿᴬᵂ").
const RAISED_RUN = new RegExp(`[${RAISED}]+(?:[\\s/+]*[${RAISED}]+)*`, 'gu');
// NFKC turns a modifier letter into its letter; the small capitals are
// letters of their own to Unicode and are named here.
const SMALL_CAPS = { ᴀ: 'A', ʙ: 'B', ᴄ: 'C', ᴅ: 'D', ᴇ: 'E', ꜰ: 'F', ɢ: 'G', ʜ: 'H', ɪ: 'I', ᴊ: 'J', ᴋ: 'K', ʟ: 'L', ᴍ: 'M', ɴ: 'N', ᴏ: 'O', ᴘ: 'P', ʀ: 'R', ꜱ: 'S', ᴛ: 'T', ᴜ: 'U', ᴠ: 'V', ᴡ: 'W', ʏ: 'Y', ᴢ: 'Z' };
const SMALL_CAP = new RegExp(`[${Object.keys(SMALL_CAPS).join('')}]`, 'g');
// Symbols, emoji and the marks that steer them, and the bullet.
const ORNAMENT = /[\p{So}\p{Sk}\p{Cf}️•·]/gu;

// Words of three letters or fewer that are words, by the list scanned.
// The rest of that length stay capitals: channels are named by initials.
const WORDS = new Set(('the and for of in on at by to vs or if is it be we my no go up new now max sky fox one two ten yes box hot top mix big red art pop web man men net '
  + 'pro all bet cup low car day hip hop fun war hit bad you mad sun bay gem wow gol uno zee geo out off old own joy boy toy zoo ice air sea law tom jim rio san cat dog kid gay '
  + 'de la le el du des del los las il di da do dos et un una und der die das von van het een con por para sur aux les mon mi tu su').split(' '));
// Those of them that bind other words, lower case inside a name.
const BINDING = new Set('the and for of in on at by to vs or de la le el du des del los las il di da et un una und der die das von van het een con por para sur aux les'.split(' '));
// Two letters that are a word and a country's or a language's code alike:
// a word only with another word after it ("Made in Chelsea", "No Event"),
// a code at the end of a name ("Kids FR", "Sport DE") and before a colon.
const ALSO_CODES = new Set('in is it be no at to de la el le du il di da do my me'.split(' '));
// Longer abbreviations that have a vowel, and a few names written their
// own way. Channel brands and sports bodies, as every provider lists them.
const WRITTEN = Object.fromEntries(('ESPN DAZN UEFA FIFA NCAA NCAAF NCAAB WNBA NASA IRIB HEVC IPTV HDTV TUDN NASCAR ESPNU '
  + 'beIN MotoGP LaLiga Yle').split(' ').map((word) => [word.toUpperCase(), word]));

const WORD = /[\p{L}\p{N}]+(?:['’][\p{L}]+)*/gu;
const VOWEL = /[AEIOUYÀ-ÆÈ-ÏÒ-ÖØ-ÝİŒ]/u;

/**
 * Whether a name is written in capitals throughout: two cased letters at
 * least, and none of them lower case. Letters without case (Arabic,
 * Hebrew) and digits do not count either way.
 * @param {string} text
 */
function shouts(text) {
  let upper = 0;
  for (const ch of text) {
    const low = ch.toLowerCase();
    const up = ch.toUpperCase();
    if (low === up) continue;
    if (ch === low) return false;
    upper++;
  }
  return upper >= 2;
}

/**
 * @param {string} text a name in capitals throughout
 */
function lowered(text) {
  let first = true;
  return text.replace(WORD, (word, offset) => {
    const leads = first;
    first = false;
    const after = text.slice(offset + word.length);
    // A number in it ("TV4", "4K", "3SAT"), one letter, or a country's
    // code in front of a name ("NO:", "IT |", which are words too): as written.
    if (/\p{N}/u.test(word) || word.length === 1 || (word.length === 2 && /^\s*[:|]/.test(after))) return word;
    const lower = word.toLocaleLowerCase();
    const capital = lower.charAt(0).toLocaleUpperCase() + lower.slice(1);
    if (WRITTEN[word]) return WRITTEN[word];
    if (WORDS.has(lower)) {
      if (ALSO_CODES.has(lower) && !/^\s+[\p{L}]{2}/u.test(after)) return word;
      return BINDING.has(lower) && !leads ? lower : capital;
    }
    if (word.length <= 3 || !VOWEL.test(word)) return word;
    return capital;
  });
}

// How many lines a picture has: said already by "4K" beside it.
const LINES = /^\d{3,4}P$/i;

/** @type {Map<string, { text: string, tags: string }>} */
const parted = new Map();
/** @type {Map<string, string>} */
const shown = new Map();
// A list of 55,000 names is drawn a screenful at a time and sorted whole:
// each name is worked out once. The caches are emptied rather than
// trimmed when they have grown past any one account's lists.
const LIMIT = 400000;

/**
 * A name's two parts: the name without its raised letters and ornaments,
 * and the raised letters as ordinary ones ("HD RAW"), '' when it has none.
 * @param {string|null|undefined} name
 * @returns {{ text: string, tags: string }}
 */
export function nameParts(name) {
  const raw = String(name ?? '');
  let hit = parted.get(raw);
  if (hit) return hit;
  const tags = [];
  let text = raw.replace(RAISED_RUN, (run) => {
    const plain = run.normalize('NFKC').replace(SMALL_CAP, (c) => SMALL_CAPS[c]).replace(/\s+/g, ' ').trim().toUpperCase();
    if (plain) tags.push(lowered(plain));
    return ' ';
  });
  text = text.replace(ORNAMENT, ' ').replace(/\s+/g, ' ')
    // What a taken-out part leaves hanging: "Name ()" and a trailing "/".
    .replace(/\(\s*\)|\[\s*\]/g, ' ').replace(/[\s/|,:-]+$/u, '').replace(/\s+/g, ' ').trim();
  // A tag the name already says ("8K Movies ⁸ᴷ") is not said twice.
  const said = new Set(text.toUpperCase().split(/[^\p{L}\p{N}]+/u));
  let fresh = tags.join(' ').split(' ').filter((tag) => tag && !said.has(tag.toUpperCase()));
  // The count of lines beside the size it repeats ("UHD 3840P", "4K 3840P").
  const sized = fresh.filter((tag) => !LINES.test(tag));
  if (sized.length || /(?<![\p{L}\p{N}])(?:4K|8K|UHD)(?![\p{L}\p{N}])/iu.test(text)) fresh = sized;
  hit = { text: text || raw.trim(), tags: text ? fresh.join(' ') : '' };
  if (parted.size > LIMIT) parted.clear();
  parted.set(raw, hit);
  return hit;
}

/**
 * A name as one line of text: tidied, in ordinary capitals, its tags after
 * it in ordinary letters ("SVT 1 HD").
 * @param {string|null|undefined} name
 * @returns {string}
 */
export function present(name) {
  const raw = String(name ?? '');
  const cache = shown;
  let hit = cache.get(raw);
  if (hit !== undefined) return hit;
  const { text, tags } = nameParts(raw);
  const cased = shouts(text) ? lowered(text) : text;
  hit = tags ? `${cased} ${tags}` : cased;
  if (cache.size > LIMIT) cache.clear();
  cache.set(raw, hit);
  return hit;
}

// What a tab already says of every group in it: "QSN+ Movies ⁴ᴷ ³⁸⁴⁰ᴾ" among
// the films is "QSN+", "4K Series" among the series "4K".
const TAB_WORDS = {
  movie: /(?<![\p{L}\p{N}])(?:movies?|films?|filme|filmy|vod)(?![\p{L}\p{N}])/giu,
  series: /(?<![\p{L}\p{N}])(?:series?|serien?|shows?)(?![\p{L}\p{N}])/giu,
};

/**
 * A group's name in the sidebar: a category's, set as a name is (its
 * words are mostly names: "Northstar Pictures", "TVX Arabia"), without the
 * picture's size in raised letters, which there describes no one title,
 * and among the films and the series without the word the tab already
 * says. A name that is nothing but that word keeps it.
 * @param {string|null|undefined} name
 * @param {string} [type] 'live', 'movie' or 'series'
 * @returns {string}
 */
export function presentGroup(name, type) {
  const words = TAB_WORDS[type];
  const { text } = nameParts(name);
  const rest = !words ? text : text.replace(words, ' ').replace(/\(\s*\)/g, ' ').replace(/\s+/g, ' ').replace(/^[\s/|,:-]+|[\s/|,:-]+$/gu, '');
  const shown = /[\p{L}\p{N}]/u.test(rest) ? rest : text;
  return shouts(shown) ? lowered(shown) : shown;
}

const ONLY_RAISED = new RegExp(`^[${RAISED}\\s/+]+$`, 'u');

/**
 * A topic's name on its chip. Among the channels the raised letters are
 * left out: there the quality is each channel's own and its row says it,
 * and the topics that then read alike are one chip (renderSubcats in
 * js/collections.js). Among the films and the series a topic's quality is
 * all that tells "Series" from "Series 4K", so it stays, without the count
 * of lines that repeats it ("4K 3840P"). '' for a topic that is nothing
 * but raised letters: the group's general one.
 * @param {string|null|undefined} name
 * @param {string} [type] 'live', 'movie' or 'series'
 * @returns {string}
 */
export function presentTopic(name, type) {
  const raw = String(name ?? '').trim();
  if (!raw || ONLY_RAISED.test(raw.replace(ORNAMENT, ''))) return '';
  const { text, tags } = nameParts(raw);
  const cased = shouts(text) ? lowered(text) : text;
  const kept = type === 'live' ? '' : tags.split(' ').filter((tag) => tag && !LINES.test(tag)).join(' ');
  return kept ? `${cased} ${kept}` : cased;
}

/**
 * A shown name apart from the tags it ends with, for a row that sets the
 * tags in a style of their own. `raw` is the provider's name the label was
 * made from: its tags are the ones looked for.
 * @param {string} label what present() or a tidier gave
 * @param {string} raw
 * @returns {[string, string]} the name, and its tags or ''
 */
export function splitTags(label, raw) {
  const { tags } = nameParts(raw);
  return tags && label.endsWith(` ${tags}`) ? [label.slice(0, -tags.length - 1), tags] : [label, ''];
}
