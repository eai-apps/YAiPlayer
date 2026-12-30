// @ts-check
// Tidying a channel name in a filtered view.
//
// The provider's name repeats what the sidebar selection already says:
// "US: NHL Ice Center Pass 3 FHD" is found under the country "USA" and the
// topic "NHL". With both filters on, the prefix distinguishes the row from
// no other visible row — it only takes space from a narrow column.
//
// What to remove is inferred from the visible set, not from the name
// alone: a prefix is stripped only when it repeats across a majority of
// rows. That is why "USA Network HD" survives intact under the country
// "USA" — the start of a name is part of the name when the others do not
// repeat it. The one exception is the chosen country's own code: under
// "Finland" the tags "FI:" and "FIN |" go whatever their share, because a
// provider mixes its spellings and leaves rows untagged, and a majority is
// then never reached — the viewer would see "FI: MTV" among clean rows. The
// full name is always in the row's title text, so nothing is lost for good.
//
// The country table the tidier keeps for that answers one more question,
// for js/logos.js: which country a label, a folder name or the tag in
// front of a channel name stands for. It is the same table either way, so
// a spelling the sidebar understands is one the logos understand too.

const WORD = /[\p{L}\p{N}]/u;
const LEADING_JUNK = /^[^\p{L}\p{N}]+/u;

// A country code at the start of a name: "US: ...", "|US| ...",
// "EX-YU | ...". The code is rarely spelled like the category's country
// ("US:" vs. "USA"), so comparing names does not find it. A hard separator
// (":" or "|") is part of the detection: without it "US Open Tennis" would
// lose its beginning. A spaced dash counts as a separator only for the
// chosen country's own codes and name (RE_CODE_DASH): "FI - MTV" under
// Finland is a tag, but "F1 - Qualifying" under Sport is a name, however
// many rows share its beginning.
const RE_CODE = /^\s*\|?\s*([\p{L}\p{N}]{2,6}(?:[-/][\p{L}\p{N}]{2,6})?)\s*[:|]/u;
// The tag most of a set begins with may be any short word a provider
// files by, not only a country's code: "Q+: Pier 1", "24/7: Pier", "DVB-T:
// Quay", "F: Dock". Looser than RE_CODE, as only a majority makes it a tag.
const RE_TAG = /^\s*\|?\s*([\p{L}\p{N}+]{1,6}(?:[-/][\p{L}\p{N}+]{1,6})?)\s*[:|]/u;
const RE_CODE_DASH = /^\s*\|?\s*([\p{L}\p{N}]{2,6}(?:[-/][\p{L}\p{N}]{2,6})?)\s*-\s/u;

// A film's or a series' title after the tag its list was filed by: "NL -
// The Harbour (2025)", "4K-Q+ - Tide", "QA-XB-S-S - Quay", "PT/BR - Cais",
// "SPT- Pier v Dock", "VQ -The Mole", and with a colon after two letters
// or after a tag of several parts, "QF: Jetty", "4K-QC: Mole"; a size
// before the tag ("4K -QC- Mole"), and a tag of two parts with only a
// space after it ("QA-SUBS Mole"). Capitals, digits and a plus only, in short parts, and a dash
// with a space on one side at least: "It - Chapter Two" is a title, and
// so are "WALL-E" and "X-Men". A mark typed in front of the tag (a stray
// Arabic vowel sign, a direction mark) goes with it. Measured on one long
// list of films and series: all but one or two names in a thousand.
const RE_FILED = /^[\s\p{M}\p{Cf}]*(?:(?:4K|8K|UHD)\s+-\s*)?(?:[A-Z]{2}-[A-Z]{2,5}\s+(?=[\p{Lu}\P{ASCII}])|(?:[A-Z0-9]{2,4}\+?|[A-Z]\+)(?:[-/=][A-Z0-9]{1,5}\+?[A-Z]?){0,3}(?:\s+-\s*|-\s+)|(?:[A-Z]{2}|[A-Z0-9]{2,4}(?:[-/=][A-Z0-9]{1,5}){1,3})\s?:\s+)(?=\S)/u;

/**
 * The tag a title was filed by, as written ("XXX-RETRO" of "XXX-RETRO - Pier",
 * "4K-Q+" of "4K-Q+ - Tide"), or null for a title without one.
 * @param {string|null|undefined} name
 * @returns {string|null}
 */
export function filedTag(name) {
  const m = RE_FILED.exec(String(name ?? ''));
  return m ? (/[A-Z0-9+]+(?:[-/=][A-Z0-9+]+)*/.exec(m[0].replace(/^[\s\p{M}\p{Cf}]+/u, ''))?.[0] ?? null) : null;
}

/**
 * A title without its filing tag, whatever the rest of its list does: for
 * telling that "Q+ - Tide" and "4K-Q+ - Tide" are one film.
 * @param {string|null|undefined} name
 * @returns {string}
 */
export const unfiled = (name) => String(name ?? '').replace(RE_FILED, '');

const wordsOf = (label) => (String(label || '').toLowerCase().match(/[\p{L}\p{N}]+/gu) || []);

// The codes providers put in front of a country's channels, by the names
// the sidebar shows for the country: the provider's own category names,
// which come in English, in the language of the country and now and then
// in Finnish, and the adjective a country's films and series are headed
// with ("Suomen", "Svenska", "Dansk", "Polskie"). Two-letter ISO codes, the three-letter ones that are common
// in listings, and a few that are neither ("EX-YU").
const COUNTRIES = [
  [['fi', 'fin'], 'finland', 'suomi', 'suomen'],
  [['se', 'swe'], 'sweden', 'sverige', 'ruotsi', 'svenska', 'svensk'],
  [['no', 'nor'], 'norway', 'norge', 'norja', 'norsk', 'norske'],
  [['dk', 'den', 'dnk'], 'denmark', 'danmark', 'tanska', 'dansk', 'danske'],
  [['is', 'ice', 'isl'], 'iceland', 'island', 'islanti', 'ísland', 'íslands', 'islands'],
  [['ee', 'est'], 'estonia', 'eesti', 'viro'],
  [['lv', 'lat', 'lva'], 'latvia', 'latvija'],
  [['lt', 'lit', 'ltu'], 'lithuania', 'lietuva', 'liettua'],
  [['de', 'ger', 'deu'], 'germany', 'deutschland', 'saksa'],
  [['at', 'aut'], 'austria', 'österreich', 'itävalta'],
  [['ch', 'sui', 'swi', 'che'], 'switzerland', 'schweiz', 'suisse', 'sveitsi'],
  [['nl', 'ned', 'nld'], 'netherlands', 'netherland', 'nederland', 'holland', 'alankomaat', 'hollanti'],
  [['be', 'bel'], 'belgium', 'belgië', 'belgique', 'belgia'],
  [['fr', 'fra'], 'france', 'ranska', 'français', 'francais'],
  [['es', 'esp', 'spa'], 'spain', 'españa', 'espana', 'espanja', 'español'],
  [['pt', 'por', 'prt'], 'portugal', 'portugali', 'português', 'portugues'],
  [['it', 'ita'], 'italy', 'italia', 'italiano'],
  [['uk', 'gb', 'eng', 'gbr'], 'united kingdom', 'uk', 'england', 'great britain', 'britain', 'iso-britannia', 'britannia', 'englanti'],
  [['ie', 'irl'], 'ireland', 'irlanti'],
  [['pl', 'pol'], 'poland', 'polska', 'puola', 'polski', 'polskie'],
  [['cz', 'cze'], 'czech', 'czechia', 'czech republic', 'česko', 'tšekki'],
  [['sk', 'svk'], 'slovakia', 'slovensko'],
  [['hu', 'hun'], 'hungary', 'magyar', 'magyarország', 'unkari'],
  [['ro', 'rou', 'rom'], 'romania', 'românia'],
  [['bg', 'bul', 'bgr'], 'bulgaria', 'bulgariya', 'българия'],
  [['gr', 'gre', 'grc'], 'greece', 'hellas', 'ελλάδα', 'kreikka'],
  [['tr', 'tur'], 'turkey', 'türkiye', 'turkki'],
  [['ru', 'rus'], 'russia', 'россия', 'venäjä'],
  [['ua', 'ukr'], 'ukraine', 'україна', 'ukraina'],
  [['rs', 'srb'], 'serbia', 'srbija'],
  [['hr', 'cro', 'hrv'], 'croatia', 'hrvatska', 'kroatia'],
  [['ba', 'bih', 'bos'], 'bosnia', 'bosna'],
  [['si', 'slo', 'svn'], 'slovenia', 'slovenija'],
  [['al', 'alb'], 'albania', 'shqipëri'],
  [['mk', 'mkd'], 'macedonia', 'north macedonia'],
  [['me', 'mne'], 'montenegro', 'crna gora'],
  [['ex-yu', 'exyu', 'yu'], 'ex-yu', 'exyu', 'ex yu', 'balkan'],
  [['us', 'usa'], 'usa', 'united states', 'america', 'yhdysvallat'],
  [['ca', 'can'], 'canada', 'kanada'],
  [['mx', 'mex'], 'mexico', 'méxico', 'meksiko'],
  [['br', 'bra'], 'brazil', 'brasil', 'brasilia'],
  [['ar', 'arg'], 'argentina'],
  [['au', 'aus'], 'australia'],
  [['nz', 'nzl'], 'new zealand'],
  [['in', 'ind'], 'india', 'intia'],
  [['pk', 'pak'], 'pakistan'],
  [['cn', 'chn'], 'china', 'kiina'],
  [['jp', 'jpn'], 'japan', 'japani'],
  [['kr', 'kor'], 'korea', 'south korea'],
  [['id', 'idn', 'ina'], 'indonesia'],
  [['vn', 'vnm'], 'vietnam', 'viet nam', 'việt nam'],
  [['ar', 'arab', 'ara'], 'arabic', 'arab', 'arabia'],
];
const CODES_BY_NAME = new Map();
const CODES_BY_CODE = new Map();
for (const [codes, ...names] of COUNTRIES) {
  for (const name of names) CODES_BY_NAME.set(name, codes);
  // "ar" is Argentina's and Arabic's alike; the first line to claim it keeps it.
  for (const code of codes) if (!CODES_BY_CODE.has(code)) CODES_BY_CODE.set(code, codes);
}

/**
 * Is this one of the codes above? Asked of the word a name begins with,
 * to tell a tag from a name: "FI | MTV" carries one, "MTV3 | HD" does not,
 * and the two look alike to a pattern that reads only the punctuation.
 */
/* ------------------------------------------------------------- searching */

// The Nordic and central-European letters that are not a letter with a mark
// hung on it: NFD leaves them whole, so they are named. Everything else —
// ä, ö, å, é, ñ, ç and the rest — comes apart on its own.
const WHOLE_LETTERS = /[øœæðđþłßıŋ]/g;
const WHOLE_LETTER = { ø: 'o', œ: 'oe', æ: 'ae', ð: 'd', đ: 'd', þ: 'th', ł: 'l', ß: 'ss', ı: 'i', ŋ: 'n' };

/**
 * A name as a search matches it: lower case, and without the marks the
 * viewer is not going to type.
 *
 * A provider's list is written in a dozen languages and read on one
 * keyboard. Matching the letters as they stand meant "elain" found nothing
 * while "Eläinkanava" sat in the list, and "sodergran" nothing while
 * "Södergran" did — and a search that answers "no matches" is read as
 * "there is no such channel", not as "type the umlaut". Both the name and
 * the query go through this, so the fold never has to be undone.
 */
export const searchKey = (text) => String(text ?? '')
  .toLowerCase()
  .replace(WHOLE_LETTERS, (c) => WHOLE_LETTER[c])
  // NFKD rather than NFD: a letter set as a superscript ("ᴴᴰ") is found
  // by the letter itself, as the player shows it (js/display.js).
  .normalize('NFKD')
  .replace(/\p{M}/gu, '')
  // Again: what a raised letter came apart into is a capital ("ᴴ" is "H").
  .toLowerCase();

/** The words of a query, folded. An empty query has none. */
export const searchTerms = (query) => searchKey(query).split(/\s+/).filter(Boolean);

/**
 * Whether a folded name holds every word of the query, wherever they sit.
 * "cnn news" finds "News CNN": a viewer types the words they remember, not
 * the order the provider filed them in.
 */
export const matchesTerms = (key, terms) => terms.every((term) => key.includes(term));

/**
 * A provider's name with its spaces set right: one between words, none at
 * the ends. A list is in alphabetical order, and a space sorts before
 * every letter: "PIER  SPORT 5", typed with two, stood above "PIER SPORT 1"
 * in its country and in every search that found both.
 * @param {unknown} name
 * @returns {string}
 */
export const spaced = (name) => String(name ?? '').replace(/\s+/g, ' ').trim();

export function isCountryCode(code) {
  return CODES_BY_CODE.has(String(code || '').toLowerCase());
}

/**
 * The ISO region the table above knows a code or a name by ("swe",
 * "Sverige" and "ruotsi" are all SE; "uk" is GB), or null: for what it
 * does not know, and for its two lines that are no country (Arabic,
 * ex-Yugoslavia).
 * @param {string} text a code or a country's name
 * @returns {string|null}
 */
export function regionOf(text) {
  const words = wordsOf(text).join(' ');
  const codes = CODES_BY_NAME.get(words) || CODES_BY_CODE.get(words);
  if (!codes || codes.includes('arab') || codes.includes('ex-yu')) return null;
  return codes[0] === 'uk' ? 'GB' : codes[0].toUpperCase();
}

/**
 * The codes a country's own name stands for, and nothing else: "world
 * latin america" is not the United States, however much "America" is one
 * of its words. This is the reading a folder name or a country column
 * needs; a provider's label, which mixes the country with a topic, needs
 * labelCodes below.
 */
export function countryCodes(name) {
  return CODES_BY_NAME.get(wordsOf(name).join(' ')) || [];
}

/**
 * The codes a sidebar label stands for: the whole label, any word of it,
 * or — when the provider writes the code where another writes the name —
 * the code the label begins with. Only the beginning, and only a code:
 * "FI" is Finland's column, while an "in" or an "is" further along a label
 * is a word of English rather than India or Iceland.
 */
export function labelCodes(label) {
  const whole = countryCodes(label);
  if (whole.length) return whole;
  const words = wordsOf(label);
  for (const word of words) {
    const hit = CODES_BY_NAME.get(word);
    if (hit) return hit;
  }
  return (words.length && CODES_BY_CODE.get(words[0])) || [];
}

/*
 * The country whose channels a browser most likely wants first, for the
 * first list an account opens and the country picker's suggestions. A
 * language stands for the country that speaks it (Finnish for Finland,
 * Swedish for Sweden); English is left out, as it says nothing about where
 * its reader is. A region says it outright — de-AT is Austria before
 * Germany, en-FI is Finland — except in US and British English: the first
 * is what most browsers are installed with wherever their owner lives, and
 * Chrome turns English of any other region into the second (a Mac set to
 * en-FI gave headless Chrome ["en-GB", "en-US", "en"]), so that neither
 * says where the reader is.
 */
const LANGUAGE_COUNTRY = { fi: 'fi', sv: 'se', nb: 'no', nn: 'no', no: 'no', da: 'dk', de: 'de', nl: 'nl', fr: 'fr', es: 'es', pt: 'br', it: 'it', pl: 'pl', tr: 'tr', cs: 'cz', hu: 'hu', ro: 'ro', hr: 'hr', sq: 'al', el: 'gr', ru: 'ru', uk: 'ua', bg: 'bg', sk: 'sk', sl: 'si', sr: 'rs', lt: 'lt', lv: 'lv', et: 'ee', id: 'id', vi: 'vn' };

/**
 * The country codes the browser's languages point to, most wanted first.
 * @param {readonly string[]} tags navigator.languages, e.g. ["en-FI", "fi-FI"]
 * @returns {string[]}
 */
export function homeCountryCodes(tags) {
  const out = [];
  const add = (code) => { if (code && !out.includes(code)) out.push(code); };
  for (const tag of tags || []) {
    const parts = String(tag || '').toLowerCase().split(/[-_]/);
    const lang = parts[0];
    // The region is the two-letter subtag after the language and any
    // script (sr-Latn-RS); a number (es-419) names no one country.
    const region = parts.slice(1).find((p) => /^[a-z]{2}$/.test(p));
    if (region && !(lang === 'en' && (region === 'us' || region === 'gb'))) add(region);
    add(LANGUAGE_COUNTRY[lang]);
  }
  return out;
}

/**
 * The languages homeCountryCodes reads, most telling first: a language
 * picked in Settings is the viewer's own word and leads, then the browser's
 * own tags. The language the interface merely derives from the browser
 * ("auto") is left out: it is the browser's first tag cut down to a bare
 * language (de-AT becomes de), and put first it made Germany win over the
 * Austria the browser names.
 * @param {string|undefined} chosen settings.lang, 'auto' or unset when none was picked
 * @param {readonly string[]} languages navigator.languages
 * @returns {string[]}
 */
export function viewerTags(chosen, languages) {
  return [...(chosen && chosen !== 'auto' ? [chosen] : []), ...(languages || [])];
}

/**
 * The group a first open of the channels starts at: the first group of the
 * browser's country, its languages taken in order, or the first group of
 * all when the catalogue has none of them.
 * @param {{ name: string }[]} groups the visible groups, in their order
 * @param {readonly string[]} tags navigator.languages
 * @returns {string|null}
 */
export function homeGroup(groups, tags) {
  if (!groups.length) return null;
  for (const code of homeCountryCodes(tags)) {
    const hit = groups.find((g) => labelCodes(g.name).includes(code));
    if (hit) return hit.name;
  }
  return groups[0].name;
}

/**
 * An episode's name as its series' page shows it: without the series' name
 * and the episode code the row already carries. Providers name episodes
 * "Silent Fjord – S01E01" or "FI: Silent Fjord (2015) S01E03 Crossing", so a
 * long series name filled every row of its own page, and the code on the
 * right said the rest again. What is left is the episode's own title, or
 * null when nothing is: the caller then says "Episode 3" in the viewer's
 * language.
 *
 * The series' name goes only from the start, and only when a separator, a
 * code or the end follows it: the series "Lost" keeps its episode "Lost
 * Souls". `series` is every name the series goes by (as listed, tidied).
 */
const EPISODE_CODE = /^(?:S\d{1,3}\s*[._-]?\s*E\d{1,4}|\d{1,2}x\d{1,4}|E[Pp]?\s?\d{1,4})(?![\p{L}\p{N}])/iu;
const EDGES = /^[\s\-–—:|.,·_/]+|[\s\-–—:|.,·_/]+$/gu;
const TITLE_WORD = /[\p{L}\p{N}]+/gu;

function seriesNames(series) {
  const out = new Set();
  for (const name of series.filter(Boolean)) {
    out.add(name);
    const bare = name.replace(/\s*[([]\s*\d{4}\s*[)\]]\s*$/u, '').replace(/^\s*[A-Z]{2,3}\s*[:|]\s*/u, '');
    out.add(bare);
    out.add(bare.replace(/^\s*[A-Z]{2,3}\s*[:|]\s*/u, ''));
  }
  return [...out].map((n) => n.match(TITLE_WORD)?.map(searchKey) || []).filter((w) => w.length);
}

/** Where `words` end in `text` when text starts with them, word by word; else -1. */
function afterWords(text, words) {
  const re = new RegExp(TITLE_WORD.source, 'gu');
  let end = -1;
  for (const word of words) {
    const m = re.exec(text);
    if (!m || searchKey(m[0]) !== word) return -1;
    end = m.index + m[0].length;
  }
  // A year in brackets right after the name belongs to it.
  const year = /^\s*[([]\s*\d{4}\s*[)\]]/u.exec(text.slice(end));
  return year ? end + year[0].length : end;
}

/**
 * Whether an episode's name is only the word for "episode" and its number,
 * in whichever language it was written ("Episode 2", "Jakso 2", "2. bölüm",
 * "2. sērija"): a provider without titles leaves that name, made in the
 * interface language of the day, and it is kept in the cache and the
 * history. Such a name is said again in the language of now.
 * @param {string} name the episode's own part of its name (episodeTitle)
 * @param {number} number the episode's number
 */
export function genericEpisode(name, number) {
  const m = /^(?:\p{L}+\s+(\d+)|(\d+)\.?\s+\p{L}+)$/u.exec(String(name ?? '').trim());
  return Boolean(m && Number(m[1] ?? m[2]) === Number(number));
}

export function episodeTitle(name, { series = [] } = {}) {
  let text = String(name ?? '').trim();
  const names = seriesNames(series).sort((a, b) => b.length - a.length);
  for (let round = 0; round < 3; round++) {
    const before = text;
    // A country prefix the list carries ("FI: ") is no part of the title.
    text = text.replace(/^\s*[A-Z]{2,3}\s*[:|]\s+/u, '');
    for (const words of names) {
      const end = afterWords(text, words);
      if (end < 0) continue;
      const rest = text.slice(end);
      if (!rest.trim() || /^\s*[-–—:|.,·_/([]/u.test(rest) || EPISODE_CODE.test(rest.trim())) { text = rest; break; }
    }
    text = text.replace(EDGES, '');
    const code = EPISODE_CODE.exec(text);
    if (code) text = text.slice(code[0].length);
    text = text.replace(EDGES, '');
    if (text === before) break;
  }
  // The series' name as the provider spelt it may not be the one the list
  // shows ("1670 (GE) - S03E01 - Sarmatian Exam" under "1670"): a code
  // standing between separators further in still marks where the
  // episode's own title begins, and what comes before it is the series.
  const inner = /(?:^|[\s\-–—:|.,_/])(?:S\d{1,3}\s*[._-]?\s*E\d{1,4}|\d{1,2}x\d{1,4})(?![\p{L}\p{N}])/iu.exec(text);
  if (inner && inner.index > 0) text = text.slice(inner.index + inner[0].length).replace(EDGES, '');
  return text || null;
}

/**
 * Builds the tidier once for the visible set rather than per row: in a
 * virtualised list the same reasoning would repeat on every scroll.
 *
 * @param {string[]} labels active filters in order, e.g. ["USA", "NHL"]
 * @param {{n:string, k?: number}[]} items the visible set; `k` tells a film or a series (1, 2) from a channel
 * @returns {((name: string) => string)|null} null when there is nothing to strip
 */
export function nameCleaner(labels, items) {
  if (!items || !items.length) return null;

  let names = items.map((item) => String(item.n || ''));
  // Asked of the names as they came: the steps below take the country's own
  // tag off them ("FR - "), and counted after that the films still tagged
  // ("4K-FR - ") were a minority, left as they were.
  const filed = Boolean(items[0].k) && names.filter((name) => RE_FILED.test(name)).length * 2 > names.length;
  const steps = [];

  // The chosen country's codes need no majority; any other code does.
  const own = new Set(labels.flatMap(labelCodes));
  const dominant = dominantCode(names);
  if (own.size || dominant) {
    steps.push((name) => stripCode(name, own, dominant));
    names = names.map((name) => stripCode(name, own, dominant) ?? name);
  }

  for (const label of labels) {
    const tokens = wordsOf(label);
    if (!tokens.length) continue;
    // The label's own words closed by a hard separator are a tag, and go
    // whatever their share: "Finland: Ava" under Finland. Without the
    // separator they may be the name — "USA Network HD" — and the majority
    // decides below.
    const tag = tagPattern(tokens);
    if (names.some((name) => tag.test(name))) {
      steps.push((name) => stripTag(name, tag));
      names = names.map((name) => stripTag(name, tag) ?? name);
    }
    let hits = 0;
    const stripped = names.map((name) => {
      const rest = stripWords(name, tokens);
      if (!rest) return name;
      hits++;
      return rest;
    });
    // An absolute majority: a rare match is part of the name, not a prefix.
    if (hits * 2 <= names.length) continue;
    steps.push((name) => stripWords(name, tokens));
    names = stripped;
  }

  // Films and series are filed by a tag where channels carry a country:
  // when most of the set begins with one, whichever it is, it goes from
  // each title, once ("EN - IT - Welcome" keeps its "IT"). Channels do
  // not get this: "F1 - Qualifying" is a name, as said above.
  if (!steps.length && !filed) return null;
  return (name) => {
    const text = String(name || '');
    return clean(filed ? text.replace(RE_FILED, '') || text : text, steps);
  };
}

const searchCleaners = new WeakMap();

/** Apply each search result's own group rules, never the mixed result set's. */
export function searchNameCleaner(groups, items) {
  const cached = searchCleaners.get(items);
  if (cached?.groups === groups) return cached.cleaner;
  const byCategory = new Map();
  const buckets = groups.map(group => ({ group, items: new Set(), clean: null }));
  for (const bucket of buckets) {
    for (const category of bucket.group.cats) {
      const id = String(category.id);
      if (!byCategory.has(id)) byCategory.set(id, []);
      byCategory.get(id).push(bucket);
    }
  }
  for (const item of items) {
    for (const id of item.cats || []) {
      for (const bucket of byCategory.get(String(id)) || []) bucket.items.add(item);
    }
  }
  for (const bucket of buckets) {
    bucket.clean = nameCleaner([bucket.group.name], [...bucket.items]);
    bucket.items.clear();
  }
  const cleaner = (name, item) => {
    for (const id of item?.cats || []) {
      for (const bucket of byCategory.get(String(id)) || []) {
        // Select the rule using the parent title, even when later applying
        // it to an episode name in that title's detail view.
        if (bucket.clean && bucket.clean(item.n) !== item.n) return bucket.clean(name);
      }
    }
    return name;
  };
  searchCleaners.set(items, { groups, cleaner });
  return cleaner;
}

/**
 * Prefixes can appear in any order ("US: NHL …", "NHL US: …"), so passes
 * are run until nothing matches any more.
 */
function clean(name, steps) {
  let rest = name;
  for (let pass = 0; pass < steps.length; pass++) {
    let changed = false;
    for (const step of steps) {
      const out = step(rest);
      if (out && out !== rest) { rest = out; changed = true; }
    }
    if (!changed) break;
  }
  return rest || name;
}

/** The set's most common country code, or null if none has a majority. */
function dominantCode(names) {
  const counts = new Map();
  for (const name of names) {
    const m = RE_TAG.exec(name);
    if (m) {
      const code = m[1].toLowerCase();
      counts.set(code, (counts.get(code) || 0) + 1);
    }
  }
  let best = null;
  let top = 0;
  for (const [code, count] of counts) {
    if (count > top) { best = code; top = count; }
  }
  return top * 2 > names.length ? best : null;
}

/**
 * An accepted code and its separator from the start of the name, or null
 * if the name starts with no code or with some other code. The chosen
 * country's own codes are accepted behind a spaced dash as well.
 */
function stripCode(name, own, dominant) {
  let m = RE_CODE.exec(name);
  if (m && (own.has(m[1].toLowerCase()) || m[1].toLowerCase() === dominant)) {
    return name.slice(m[0].length).replace(LEADING_JUNK, '');
  }
  m = dominant ? RE_TAG.exec(name) : null;
  if (m && m[1].toLowerCase() === dominant) return name.slice(m[0].length).replace(LEADING_JUNK, '');
  m = RE_CODE_DASH.exec(name);
  if (m && own.has(m[1].toLowerCase())) return name.slice(m[0].length).replace(LEADING_JUNK, '');
  return null;
}

const escapeRe = (text) => text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');

/** The label's words, in order, closed by a hard separator or a spaced dash. */
function tagPattern(tokens) {
  const words = tokens.map(escapeRe).join('[^\\p{L}\\p{N}]+');
  return new RegExp(`^[^\\p{L}\\p{N}]*${words}(?![\\p{L}\\p{N}])\\s*(?:[:|]|-\\s)`, 'iu');
}

function stripTag(name, pattern) {
  const m = pattern.exec(name);
  if (!m) return null;
  return name.slice(m[0].length).replace(LEADING_JUNK, '') || null;
}

/**
 * The given words from the start of the name, ignoring punctuation: "NHL"
 * matches "NHL Ice Center" and "- NHL | Ice Center" alike. A word must end
 * at a boundary, so that "US" does not cut into "USA Network".
 */
function stripWords(name, tokens) {
  const lower = name.toLowerCase();
  let i = 0;
  for (const token of tokens) {
    while (i < name.length && !WORD.test(name[i])) i++;
    if (!lower.startsWith(token, i)) return null;
    const end = i + token.length;
    if (end < name.length && WORD.test(name[end])) return null;
    i = end;
  }
  return name.slice(i).replace(LEADING_JUNK, '') || null;
}
