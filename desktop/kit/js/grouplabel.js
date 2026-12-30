// @ts-check
// A group's name in the viewer's language.
//
// A provider names its groups by a code ("FI", "SR", "KU") or by a name in
// its own language ("Sweden", "Türkiye", "GREEK"). Where that is a country
// or a language, the sidebar says it in the language of the interface:
// "Suomi", "Serbia", "kurdi". The group itself keeps the provider's name:
// that is what a star, a filter and the address are stored by, so the
// label is only ever shown.
//
// A code alone is not to be trusted. One provider's "SR" is Serbia (ISO
// has it for Suriname), its "BH" Bosnia, "TN" Taiwan and "AR" two hundred
// Arabic categories beside one of Argentina's. So a code is read against
// what the group's own topics say ("SR| Serbia HD"): the country most of
// them name wins over the code's, and a code whose topics name several
// other countries is left as it was written. Nothing here knows any
// provider: it is all read from the list.

import { filedTag, regionOf, searchKey } from './name.js';
import { present, presentTopic } from './display.js';
import { genreName } from './genres.js';

const fold = (/** @type {string} */ text) => searchKey(text).replace(/[^\p{L}\p{N}]+/gu, ' ').trim();

/** @typedef {{ region: string, also?: object } | { language: string } | { term: string }} Reading */

// What listings write that ISO does not: a part of the world by its UN
// code. Intl names Latin America everywhere; Africa, Asia and Europe it
// names in Node and not in Chrome, whose data leaves the continents out,
// so those three are written here in the interface's thirty languages.
const AREAS = { afr: '002', africa: '002', asia: '142', europe: '150', lat: '419', latino: '419', latam: '419', 'latin america': '419' };
// A code that is a country's by ISO and, in listings, a language's or an
// area's when its topics say it is not that country.
// "SR" is Suriname's by ISO and Serbia's in every listing seen.
const OTHERWISE = { ar: { language: 'ar' }, la: { region: '419' }, sr: { region: 'RS' } };
// English, which no topic ever names: "EN - Comedy".
const LANGUAGE_CODES = new Set(['en']);
// Whose full name is a sentence: "Hong Kong SAR China".
const SHORT = new Set(['HK', 'MO']);

/** @type {Record<string, Record<string, string>>} */
const CONTINENTS = {
  '002': { en: 'Africa', fi: 'Afrikka', sv: 'Afrika', nb: 'Afrika', da: 'Afrika', de: 'Afrika', nl: 'Afrika', fr: 'Afrique', es: 'África', pt: 'África', it: 'Africa', pl: 'Afryka', tr: 'Afrika', cs: 'Afrika', hu: 'Afrika', ro: 'Africa', hr: 'Afrika', sq: 'Afrikë', el: 'Αφρική', ru: 'Африка', uk: 'Африка', bg: 'Африка', sk: 'Afrika', sl: 'Afrika', sr: 'Afrika', lt: 'Afrika', lv: 'Āfrika', et: 'Aafrika', id: 'Afrika', vi: 'Châu Phi' },
  '142': { en: 'Asia', fi: 'Aasia', sv: 'Asien', nb: 'Asia', da: 'Asien', de: 'Asien', nl: 'Azië', fr: 'Asie', es: 'Asia', pt: 'Ásia', it: 'Asia', pl: 'Azja', tr: 'Asya', cs: 'Asie', hu: 'Ázsia', ro: 'Asia', hr: 'Azija', sq: 'Azi', el: 'Ασία', ru: 'Азия', uk: 'Азія', bg: 'Азия', sk: 'Ázia', sl: 'Azija', sr: 'Azija', lt: 'Azija', lv: 'Āzija', et: 'Aasia', id: 'Asia', vi: 'Châu Á' },
  '150': { en: 'Europe', fi: 'Eurooppa', sv: 'Europa', nb: 'Europa', da: 'Europa', de: 'Europa', nl: 'Europa', fr: 'Europe', es: 'Europa', pt: 'Europa', it: 'Europa', pl: 'Europa', tr: 'Avrupa', cs: 'Evropa', hu: 'Európa', ro: 'Europa', hr: 'Europa', sq: 'Evropë', el: 'Ευρώπη', ru: 'Европа', uk: 'Європа', bg: 'Европа', sk: 'Európa', sl: 'Evropa', sr: 'Evropa', lt: 'Europa', lv: 'Eiropa', et: 'Euroopa', id: 'Eropa', vi: 'Châu Âu' },
};

// What a group is that is neither a country nor a language, and that
// listings write alike: the countries that were Yugoslavia, the Nordic
// ones, adult entertainment, pictures to rest by. Intl has no name for these.
/** @type {Record<string, Record<string, string>>} */
const TERMS = {
  exyu: { en: 'Former Yugoslavia', fi: 'Entinen Jugoslavia', sv: 'Forna Jugoslavien', nb: 'Tidligere Jugoslavia', da: 'Tidligere Jugoslavien', de: 'Ehemaliges Jugoslawien', nl: 'Voormalig Joegoslavië', fr: 'Ex-Yougoslavie', es: 'Antigua Yugoslavia', pt: 'Antiga Jugoslávia', it: 'Ex Jugoslavia', pl: 'Była Jugosławia', tr: 'Eski Yugoslavya', cs: 'Bývalá Jugoslávie', hu: 'Volt Jugoszlávia', ro: 'Fosta Iugoslavie', hr: 'Bivša Jugoslavija', sq: 'Ish-Jugosllavia', el: 'Πρώην Γιουγκοσλαβία', ru: 'Бывшая Югославия', uk: 'Колишня Югославія', bg: 'Бивша Югославия', sk: 'Bývalá Juhoslávia', sl: 'Nekdanja Jugoslavija', sr: 'Bivša Jugoslavija', lt: 'Buvusi Jugoslavija', lv: 'Bijusī Dienvidslāvija', et: 'Endine Jugoslaavia', id: 'Bekas Yugoslavia', vi: 'Nam Tư cũ' },
  adults: { en: 'Adult', fi: 'Aikuisviihde', sv: 'För vuxna', nb: 'For voksne', da: 'For voksne', de: 'Für Erwachsene', nl: 'Voor volwassenen', fr: 'Pour adultes', es: 'Para adultos', pt: 'Para adultos', it: 'Per adulti', pl: 'Dla dorosłych', tr: 'Yetişkin', cs: 'Pro dospělé', hu: 'Felnőtt tartalom', ro: 'Pentru adulți', hr: 'Za odrasle', sq: 'Për të rritur', el: 'Για ενήλικες', ru: 'Для взрослых', uk: 'Для дорослих', bg: 'За възрастни', sk: 'Pre dospelých', sl: 'Za odrasle', sr: 'Za odrasle', lt: 'Suaugusiems', lv: 'Pieaugušajiem', et: 'Täiskasvanutele', id: 'Dewasa', vi: 'Người lớn' },
  nordic: { en: 'Nordic countries', fi: 'Pohjoismaat', sv: 'Norden', nb: 'Norden', da: 'Norden', de: 'Nordische Länder', nl: 'Noordse landen', fr: 'Pays nordiques', es: 'Países nórdicos', pt: 'Países nórdicos', it: 'Paesi nordici', pl: 'Kraje nordyckie', tr: 'Kuzey ülkeleri', cs: 'Severské země', hu: 'Északi országok', ro: 'Țările nordice', hr: 'Nordijske zemlje', sq: 'Vendet nordike', el: 'Βόρειες χώρες', ru: 'Северные страны', uk: 'Північні країни', bg: 'Северни страни', sk: 'Severské krajiny', sl: 'Nordijske države', sr: 'Nordijske zemlje', lt: 'Šiaurės šalys', lv: 'Ziemeļvalstis', et: 'Põhjamaad', id: 'Negara Nordik', vi: 'Bắc Âu' },
  caribbean: { en: 'Caribbean', fi: 'Karibia', sv: 'Karibien', nb: 'Karibia', da: 'Caribien', de: 'Karibik', nl: 'Caraïben', fr: 'Caraïbes', es: 'Caribe', pt: 'Caraíbas', it: 'Caraibi', pl: 'Karaiby', tr: 'Karayipler', cs: 'Karibik', hu: 'Karib-térség', ro: 'Caraibe', hr: 'Karibi', sq: 'Karaibe', el: 'Καραϊβική', ru: 'Карибы', uk: 'Кариби', bg: 'Кариби', sk: 'Karibik', sl: 'Karibi', sr: 'Karibi', lt: 'Karibai', lv: 'Karību reģions', et: 'Kariibi', id: 'Karibia', vi: 'Caribe' },
  tennis: { en: 'Tennis', fi: 'Tennis', sv: 'Tennis', nb: 'Tennis', da: 'Tennis', de: 'Tennis', nl: 'Tennis', fr: 'Tennis', es: 'Tenis', pt: 'Ténis', it: 'Tennis', pl: 'Tenis', tr: 'Tenis', cs: 'Tenis', hu: 'Tenisz', ro: 'Tenis', hr: 'Tenis', sq: 'Tenis', el: 'Τένις', ru: 'Теннис', uk: 'Теніс', bg: 'Тенис', sk: 'Tenis', sl: 'Tenis', sr: 'Tenis', lt: 'Tenisas', lv: 'Teniss', et: 'Tennis', id: 'Tenis', vi: 'Quần vợt' },
  sports: { en: 'Sports', fi: 'Urheilu', sv: 'Sport', nb: 'Sport', da: 'Sport', de: 'Sport', nl: 'Sport', fr: 'Sport', es: 'Deportes', pt: 'Desporto', it: 'Sport', pl: 'Sport', tr: 'Spor', cs: 'Sport', hu: 'Sport', ro: 'Sport', hr: 'Sport', sq: 'Sport', el: 'Αθλητικά', ru: 'Спорт', uk: 'Спорт', bg: 'Спорт', sk: 'Šport', sl: 'Šport', sr: 'Sport', lt: 'Sportas', lv: 'Sports', et: 'Sport', id: 'Olahraga', vi: 'Thể thao' },
  // A province, which Intl does not name: French Canada's films and series are filed by it.
  quebec: { en: 'Quebec', fi: 'Quebec', sv: 'Québec', nb: 'Québec', da: 'Québec', de: 'Québec', nl: 'Quebec', fr: 'Québec', es: 'Quebec', pt: 'Quebeque', it: 'Québec', pl: 'Quebec', tr: 'Québec', cs: 'Québec', hu: 'Québec', ro: 'Québec', hr: 'Québec', sq: 'Kebek', el: 'Κεμπέκ', ru: 'Квебек', uk: 'Квебек', bg: 'Квебек', sk: 'Québec', sl: 'Québec', sr: 'Kvebek', lt: 'Kvebekas', lv: 'Kvebeka', et: 'Québec', id: 'Quebec', vi: 'Québec' },
  // A series of tournaments goes by its English name in every language.
  worldtour: { en: 'World Tour' },
  relax: { en: 'Relaxation', fi: 'Rentoutuminen', sv: 'Avkoppling', nb: 'Avslapning', da: 'Afslapning', de: 'Entspannung', nl: 'Ontspanning', fr: 'Détente', es: 'Relajación', pt: 'Relaxamento', it: 'Relax', pl: 'Relaks', tr: 'Rahatlama', cs: 'Relaxace', hu: 'Relaxáció', ro: 'Relaxare', hr: 'Opuštanje', sq: 'Relaksim', el: 'Χαλάρωση', ru: 'Релакс', uk: 'Релакс', bg: 'Релакс', sk: 'Relax', sl: 'Sprostitev', sr: 'Opuštanje', lt: 'Atsipalaidavimas', lv: 'Relaksācija', et: 'Lõõgastus', id: 'Relaksasi', vi: 'Thư giãn' },
  // What a channel is about, as lists that file by subject write it (a
  // public list's thirty tags, 2026-11-29). "General", "Movies" and
  // "Series" are the interface's own words for the chip and the tabs. The
  // rest of such words are genres, and come from js/genres.js (said).
  auto: { en: 'Auto', fi: 'Autot', sv: 'Motor', nb: 'Motor', da: 'Motor', de: 'Auto', nl: 'Auto', fr: 'Auto', es: 'Motor', pt: 'Automóveis', it: 'Motori', pl: 'Motoryzacja', tr: 'Otomobil', cs: 'Auto-moto', hu: 'Autó', ro: 'Auto', hr: 'Auto-moto', sq: 'Auto', el: 'Αυτοκίνητο', ru: 'Авто', uk: 'Авто', bg: 'Авто', sk: 'Auto-moto', sl: 'Avto-moto', sr: 'Auto-moto', lt: 'Automobiliai', lv: 'Auto', et: 'Auto', id: 'Otomotif', vi: 'Ô tô' },
  business: { en: 'Business', fi: 'Talous', sv: 'Ekonomi', nb: 'Økonomi', da: 'Erhverv', de: 'Wirtschaft', nl: 'Zakelijk', fr: 'Économie', es: 'Negocios', pt: 'Negócios', it: 'Economia', pl: 'Biznes', tr: 'İş dünyası', cs: 'Byznys', hu: 'Üzlet', ro: 'Afaceri', hr: 'Poslovanje', sq: 'Biznes', el: 'Επιχειρήσεις', ru: 'Бизнес', uk: 'Бізнес', bg: 'Бизнес', sk: 'Biznis', sl: 'Posel', sr: 'Biznis', lt: 'Verslas', lv: 'Bizness', et: 'Äri', id: 'Bisnis', vi: 'Kinh doanh' },
  classic: { en: 'Classic', fi: 'Klassikot', sv: 'Klassiker', nb: 'Klassikere', da: 'Klassikere', de: 'Klassiker', nl: 'Klassiekers', fr: 'Classiques', es: 'Clásicos', pt: 'Clássicos', it: 'Classici', pl: 'Klasyka', tr: 'Klasikler', cs: 'Klasika', hu: 'Klasszikusok', ro: 'Clasice', hr: 'Klasici', sq: 'Klasikë', el: 'Κλασικά', ru: 'Классика', uk: 'Класика', bg: 'Класика', sk: 'Klasika', sl: 'Klasika', sr: 'Klasici', lt: 'Klasika', lv: 'Klasika', et: 'Klassika', id: 'Klasik', vi: 'Kinh điển' },
  cooking: { en: 'Cooking', fi: 'Ruoka', sv: 'Matlagning', nb: 'Mat', da: 'Mad', de: 'Kochen', nl: 'Koken', fr: 'Cuisine', es: 'Cocina', pt: 'Culinária', it: 'Cucina', pl: 'Kulinaria', tr: 'Yemek', cs: 'Vaření', hu: 'Főzés', ro: 'Gastronomie', hr: 'Kulinarstvo', sq: 'Gatim', el: 'Μαγειρική', ru: 'Кулинария', uk: 'Кулінарія', bg: 'Кулинария', sk: 'Varenie', sl: 'Kulinarika', sr: 'Kulinarstvo', lt: 'Kulinarija', lv: 'Kulinārija', et: 'Kokandus', id: 'Kuliner', vi: 'Ẩm thực' },
  culture: { en: 'Culture', fi: 'Kulttuuri', sv: 'Kultur', nb: 'Kultur', da: 'Kultur', de: 'Kultur', nl: 'Cultuur', fr: 'Culture', es: 'Cultura', pt: 'Cultura', it: 'Cultura', pl: 'Kultura', tr: 'Kültür', cs: 'Kultura', hu: 'Kultúra', ro: 'Cultură', hr: 'Kultura', sq: 'Kulturë', el: 'Πολιτισμός', ru: 'Культура', uk: 'Культура', bg: 'Култура', sk: 'Kultúra', sl: 'Kultura', sr: 'Kultura', lt: 'Kultūra', lv: 'Kultūra', et: 'Kultuur', id: 'Budaya', vi: 'Văn hóa' },
  education: { en: 'Education', fi: 'Opetus', sv: 'Utbildning', nb: 'Utdanning', da: 'Uddannelse', de: 'Bildung', nl: 'Educatie', fr: 'Éducation', es: 'Educación', pt: 'Educação', it: 'Istruzione', pl: 'Edukacja', tr: 'Eğitim', cs: 'Vzdělávání', hu: 'Oktatás', ro: 'Educație', hr: 'Obrazovanje', sq: 'Arsim', el: 'Εκπαίδευση', ru: 'Образование', uk: 'Освіта', bg: 'Образование', sk: 'Vzdelávanie', sl: 'Izobraževanje', sr: 'Obrazovanje', lt: 'Švietimas', lv: 'Izglītība', et: 'Haridus', id: 'Pendidikan', vi: 'Giáo dục' },
  entertainment: { en: 'Entertainment', fi: 'Viihde', sv: 'Underhållning', nb: 'Underholdning', da: 'Underholdning', de: 'Unterhaltung', nl: 'Amusement', fr: 'Divertissement', es: 'Entretenimiento', pt: 'Entretenimento', it: 'Intrattenimento', pl: 'Rozrywka', tr: 'Eğlence', cs: 'Zábava', hu: 'Szórakozás', ro: 'Divertisment', hr: 'Zabava', sq: 'Argëtim', el: 'Ψυχαγωγία', ru: 'Развлечения', uk: 'Розваги', bg: 'Развлечения', sk: 'Zábava', sl: 'Zabava', sr: 'Zabava', lt: 'Pramogos', lv: 'Izklaide', et: 'Meelelahutus', id: 'Hiburan', vi: 'Giải trí' },
  general: { en: 'General', fi: 'Yleiset', sv: 'Allmänt', nb: 'Generelt', da: 'Generelt', de: 'Allgemein', nl: 'Algemeen', fr: 'Général', es: 'General', pt: 'Geral', it: 'Generale', pl: 'Ogólne', tr: 'Genel', cs: 'Obecné', hu: 'Általános', ro: 'General', hr: 'Općenito', sq: 'Të përgjithshme', el: 'Γενικά', ru: 'Общее', uk: 'Загальні', bg: 'Общи', sk: 'Všeobecné', sl: 'Splošno', sr: 'Opšte', lt: 'Bendra', lv: 'Vispārīgi', et: 'Üldine', id: 'Umum', vi: 'Chung' },
  interactive: { en: 'Interactive', fi: 'Interaktiiviset', sv: 'Interaktivt', nb: 'Interaktivt', da: 'Interaktivt', de: 'Interaktiv', nl: 'Interactief', fr: 'Interactif', es: 'Interactivo', pt: 'Interativo', it: 'Interattivi', pl: 'Interaktywne', tr: 'İnteraktif', cs: 'Interaktivní', hu: 'Interaktív', ro: 'Interactiv', hr: 'Interaktivno', sq: 'Interaktive', el: 'Διαδραστικά', ru: 'Интерактив', uk: 'Інтерактив', bg: 'Интерактивни', sk: 'Interaktívne', sl: 'Interaktivno', sr: 'Interaktivno', lt: 'Interaktyvūs', lv: 'Interaktīvi', et: 'Interaktiivne', id: 'Interaktif', vi: 'Tương tác' },
  legislative: { en: 'Legislative', fi: 'Parlamentti', sv: 'Parlament', nb: 'Parlament', da: 'Parlament', de: 'Parlament', nl: 'Parlement', fr: 'Parlement', es: 'Parlamento', pt: 'Parlamento', it: 'Parlamento', pl: 'Parlament', tr: 'Meclis', cs: 'Parlament', hu: 'Parlament', ro: 'Parlament', hr: 'Parlament', sq: 'Parlament', el: 'Κοινοβούλιο', ru: 'Парламент', uk: 'Парламент', bg: 'Парламент', sk: 'Parlament', sl: 'Parlament', sr: 'Parlament', lt: 'Parlamentas', lv: 'Parlaments', et: 'Parlament', id: 'Parlemen', vi: 'Nghị viện' },
  lifestyle: { en: 'Lifestyle', fi: 'Elämäntyyli', sv: 'Livsstil', nb: 'Livsstil', da: 'Livsstil', de: 'Lifestyle', nl: 'Lifestyle', fr: 'Art de vivre', es: 'Estilo de vida', pt: 'Estilo de vida', it: 'Lifestyle', pl: 'Styl życia', tr: 'Yaşam tarzı', cs: 'Životní styl', hu: 'Életmód', ro: 'Stil de viață', hr: 'Životni stil', sq: 'Stil jetese', el: 'Τρόπος ζωής', ru: 'Стиль жизни', uk: 'Стиль життя', bg: 'Начин на живот', sk: 'Životný štýl', sl: 'Življenjski slog', sr: 'Životni stil', lt: 'Gyvenimo būdas', lv: 'Dzīvesstils', et: 'Elustiil', id: 'Gaya hidup', vi: 'Phong cách sống' },
  movies: { en: 'Movies', fi: 'Elokuvat', sv: 'Filmer', nb: 'Filmer', da: 'Film', de: 'Filme', nl: 'Films', fr: 'Films', es: 'Películas', pt: 'Filmes', it: 'Film', pl: 'Filmy', tr: 'Filmler', cs: 'Filmy', hu: 'Filmek', ro: 'Filme', hr: 'Filmovi', sq: 'Filma', el: 'Ταινίες', ru: 'Фильмы', uk: 'Фільми', bg: 'Филми', sk: 'Filmy', sl: 'Filmi', sr: 'Filmovi', lt: 'Filmai', lv: 'Filmas', et: 'Filmid', id: 'Film', vi: 'Phim' },
  outdoor: { en: 'Outdoor', fi: 'Ulkoilu', sv: 'Friluftsliv', nb: 'Friluftsliv', da: 'Friluftsliv', de: 'Outdoor', nl: 'Outdoor', fr: 'Plein air', es: 'Aire libre', pt: 'Ar livre', it: 'Outdoor', pl: 'Outdoor', tr: 'Açık hava', cs: 'Outdoor', hu: 'Szabadtéri', ro: 'Aer liber', hr: 'Na otvorenom', sq: 'Në natyrë', el: 'Υπαίθρια', ru: 'Активный отдых', uk: 'Активний відпочинок', bg: 'На открито', sk: 'Outdoor', sl: 'Na prostem', sr: 'Na otvorenom', lt: 'Lauke', lv: 'Brīvā dabā', et: 'Vabas õhus', id: 'Luar ruang', vi: 'Ngoài trời' },
  public: { en: 'Public', fi: 'Julkinen palvelu', sv: 'Public service', nb: 'Allmennkringkasting', da: 'Public service', de: 'Öffentlich-rechtlich', nl: 'Publieke omroep', fr: 'Service public', es: 'Públicos', pt: 'Públicos', it: 'Pubblici', pl: 'Publiczne', tr: 'Kamu', cs: 'Veřejnoprávní', hu: 'Közszolgálati', ro: 'Publice', hr: 'Javni', sq: 'Publike', el: 'Δημόσια', ru: 'Общественные', uk: 'Суспільні', bg: 'Обществени', sk: 'Verejnoprávne', sl: 'Javni', sr: 'Javni', lt: 'Visuomeniniai', lv: 'Sabiedriskie', et: 'Avalik-õiguslik', id: 'Publik', vi: 'Công cộng' },
  religious: { en: 'Religious', fi: 'Uskonto', sv: 'Religion', nb: 'Religion', da: 'Religion', de: 'Religion', nl: 'Religie', fr: 'Religion', es: 'Religión', pt: 'Religião', it: 'Religione', pl: 'Religia', tr: 'Din', cs: 'Náboženství', hu: 'Vallás', ro: 'Religie', hr: 'Religija', sq: 'Fe', el: 'Θρησκεία', ru: 'Религия', uk: 'Релігія', bg: 'Религия', sk: 'Náboženstvo', sl: 'Religija', sr: 'Religija', lt: 'Religija', lv: 'Reliģija', et: 'Religioon', id: 'Religi', vi: 'Tôn giáo' },
  science: { en: 'Science', fi: 'Tiede', sv: 'Vetenskap', nb: 'Vitenskap', da: 'Videnskab', de: 'Wissenschaft', nl: 'Wetenschap', fr: 'Science', es: 'Ciencia', pt: 'Ciência', it: 'Scienza', pl: 'Nauka', tr: 'Bilim', cs: 'Věda', hu: 'Tudomány', ro: 'Știință', hr: 'Znanost', sq: 'Shkencë', el: 'Επιστήμη', ru: 'Наука', uk: 'Наука', bg: 'Наука', sk: 'Veda', sl: 'Znanost', sr: 'Nauka', lt: 'Mokslas', lv: 'Zinātne', et: 'Teadus', id: 'Sains', vi: 'Khoa học' },
  series: { en: 'Series', fi: 'Sarjat', sv: 'Serier', nb: 'Serier', da: 'Serier', de: 'Serien', nl: 'Series', fr: 'Séries', es: 'Series', pt: 'Séries', it: 'Serie', pl: 'Seriale', tr: 'Diziler', cs: 'Seriály', hu: 'Sorozatok', ro: 'Seriale', hr: 'Serije', sq: 'Seriale', el: 'Σειρές', ru: 'Сериалы', uk: 'Серіали', bg: 'Сериали', sk: 'Seriály', sl: 'Serije', sr: 'Serije', lt: 'Serialai', lv: 'Seriāli', et: 'Sarjad', id: 'Serial', vi: 'Phim bộ' },
  shop: { en: 'Shop', fi: 'Ostoskanavat', sv: 'Shopping', nb: 'Shopping', da: 'Shopping', de: 'Shopping', nl: 'Winkelen', fr: 'Téléachat', es: 'Compras', pt: 'Compras', it: 'Shopping', pl: 'Zakupy', tr: 'Alışveriş', cs: 'Nákupy', hu: 'Vásárlás', ro: 'Cumpărături', hr: 'Kupovina', sq: 'Blerje', el: 'Αγορές', ru: 'Покупки', uk: 'Покупки', bg: 'Пазаруване', sk: 'Nákupy', sl: 'Nakupovanje', sr: 'Kupovina', lt: 'Apsipirkimas', lv: 'Iepirkšanās', et: 'Ostlemine', id: 'Belanja', vi: 'Mua sắm' },
  travel: { en: 'Travel', fi: 'Matkailu', sv: 'Resor', nb: 'Reise', da: 'Rejser', de: 'Reisen', nl: 'Reizen', fr: 'Voyage', es: 'Viajes', pt: 'Viagens', it: 'Viaggi', pl: 'Podróże', tr: 'Seyahat', cs: 'Cestování', hu: 'Utazás', ro: 'Călătorii', hr: 'Putovanja', sq: 'Udhëtime', el: 'Ταξίδια', ru: 'Путешествия', uk: 'Подорожі', bg: 'Пътувания', sk: 'Cestovanie', sl: 'Potovanja', sr: 'Putovanja', lt: 'Kelionės', lv: 'Ceļojumi', et: 'Reisimine', id: 'Perjalanan', vi: 'Du lịch' },
  weather: { en: 'Weather', fi: 'Sää', sv: 'Väder', nb: 'Vær', da: 'Vejr', de: 'Wetter', nl: 'Weer', fr: 'Météo', es: 'Tiempo', pt: 'Clima', it: 'Meteo', pl: 'Pogoda', tr: 'Hava durumu', cs: 'Počasí', hu: 'Időjárás', ro: 'Meteo', hr: 'Vrijeme', sq: 'Moti', el: 'Καιρός', ru: 'Погода', uk: 'Погода', bg: 'Времето', sk: 'Počasie', sl: 'Vreme', sr: 'Vreme', lt: 'Orai', lv: 'Laikapstākļi', et: 'Ilm', id: 'Cuaca', vi: 'Thời tiết' },
};
// The ways each is written, folded: "EX-YU", "EXYU", "For Adults", "XXX".
const TERM_OF = {
  exyu: 'exyu', 'ex yu': 'exyu', 'ex yugoslavia': 'exyu', ex: 'exyu', yu: 'exyu',
  adults: 'adults', adult: 'adults', 'for adults': 'adults', 'adults only': 'adults', xxx: 'adults',
  relax: 'relax', rx: 'relax', relaxation: 'relax',
  quebec: 'quebec', qc: 'quebec',
  caribbean: 'caribbean', tennis: 'tennis', ts: 'tennis', 'world tour': 'worldtour', wt: 'worldtour',
  nordic: 'nordic', nordics: 'nordic', norden: 'nordic', 'nordic countries': 'nordic',
  sports: 'sports',
  auto: 'auto', business: 'business', classic: 'classic', cooking: 'cooking', culture: 'culture', education: 'education', entertainment: 'entertainment', general: 'general', interactive: 'interactive', legislative: 'legislative', lifestyle: 'lifestyle', movies: 'movies', outdoor: 'outdoor', public: 'public', religious: 'religious', science: 'science', series: 'series', shop: 'shop', travel: 'travel', weather: 'weather',
};

// The sports a topic may begin with. A group whose topics are several of
// these is the sports, whatever it is called: one list filed basketball,
// ice hockey, rugby and Formula 1 as topics of "Soccer".
const SPORTS = new Set(('soccer football basketball hockey rugby baseball tennis golf boxing cricket handball volleyball cycling racing wrestling darts snooker athletics '
  + 'motorsport motogp formula ufc mma wwe nba nhl nfl mlb afl f1 american ice').split(' '));

/** Whether a group's topics are sports: three of them at least, and most. */
function sportsTopics(topics) {
  const named = new Set();
  for (const topic of topics) {
    const word = fold(topic || '').split(' ')[0];
    if (SPORTS.has(word)) named.add(fold(topic || ''));
  }
  return named.size >= 3 && named.size * 2 > topics.length;
}

/** @type {{ regions: Map<string, string>, languages: Map<string, string> } | null} */
let english = null;

/** Every country's and language's English name, folded, to its code. */
function names() {
  if (english) return english;
  english = { regions: new Map(), languages: new Map() };
  let region = null;
  let language = null;
  try {
    region = new Intl.DisplayNames(['en'], { type: 'region', fallback: 'none' });
    language = new Intl.DisplayNames(['en'], { type: 'language', fallback: 'none' });
  } catch { return english; }
  const A = 65;
  for (let i = 0; i < 26; i++) for (let j = 0; j < 26; j++) {
    const code = String.fromCharCode(A + i, A + j);
    if (code === 'ZZ') continue;   // "Unknown Region" is a name too
    const land = region.of(code);
    if (land) english.regions.set(fold(land), code);
    const tongue = language.of(code.toLowerCase());
    if (tongue) english.languages.set(fold(tongue), code.toLowerCase());
  }
  // What listings still write where Intl has moved on.
  english.languages.set('bengali', 'bn');
  english.languages.set('farsi', 'fa');
  return english;
}

/**
 * The country or the language a name stands for, whole: "Sweden",
 * "Sverige", "South Korea", "Turkish".
 * @param {string} folded
 * @returns {Reading|null}
 */
function named(folded) {
  if (!folded) return null;
  if (TERM_OF[folded]) return { term: TERM_OF[folded] };
  const region = regionOf(folded) || names().regions.get(folded) || AREAS[folded];
  // A two-letter word is a code, and codes are read below with their topics.
  if (region && folded.length > 2) return { region };
  const language = names().languages.get(folded);
  return language ? { language } : null;
}

/** What a topic begins by naming, its first three words at most. */
function leading(sub) {
  const words = fold(sub || '').split(' ').filter(Boolean);
  for (let n = Math.min(3, words.length); n > 0; n--) {
    const hit = named(words.slice(0, n).join(' '));
    if (hit) return hit;
  }
  return null;
}

const validRegion = (/** @type {string} */ code) => {
  try { return code !== 'ZZ' && Boolean(new Intl.DisplayNames(['en'], { type: 'region', fallback: 'none' }).of(code)); } catch { return false; }
};

/** Whether a code's letters are a word's, in order and from its first: "cr" and "caribbean". */
function abbreviates(code, word) {
  if (code[0] !== word[0]) return false;
  let at = 0;
  for (const letter of code) {
    at = word.indexOf(letter, at) + 1;
    if (!at) return false;
  }
  return true;
}

/**
 * @param {string} code as written: "FI", "uk", "SWE"
 * @param {(string|null)[]} topics the group's topics
 * @returns {Reading|null}
 */
function readCode(code, topics) {
  const lower = code.toLowerCase();
  if (TERM_OF[lower]) return { term: TERM_OF[lower] };
  const own = regionOf(lower) || (lower.length === 2 && validRegion(code.toUpperCase()) ? code.toUpperCase() : null);
  const regions = new Map();
  const languages = new Set();
  /** @type {Reading|null} */
  let said = null;
  let hits = 0;
  for (const topic of topics) {
    const hit = leading(topic);
    if (hit && 'region' in hit) { regions.set(hit.region, (regions.get(hit.region) || 0) + 1); hits++; }
    else if (hit && 'language' in hit) languages.add(hit.language);
    else if (hit && 'term' in hit && !said && abbreviates(lower, hit.term)) said = hit;
  }
  // A part of the world holds countries: its topics naming one say nothing.
  if (!own && AREAS[lower]) return { region: AREAS[lower] };
  const named = own ? regions.get(own) || 0 : 0;
  let top = null;
  for (const [region, count] of regions) if (region !== own && (!top || count > top.count)) top = { region, count };
  // Another country, when at least half the topics begin with its name.
  if (top && top.count > named && top.count * 2 >= topics.length) return { region: top.region };
  // A topic beginning with what the code shortens, and none naming the
  // code's country: "CR| Caribbean" is the Caribbean, not Costa Rica.
  if (!named && said) return said;
  // The topics naming the language the code stands for, and never its
  // country: "BN - Bengali" is Bengali, not Brunei.
  if (!named && languages.has(lower)) return { language: lower };
  if (own) {
    // "AR", "LA" and "SR" are their ISO country's only where the topics say so.
    if (OTHERWISE[lower]) return named && named * 2 >= hits ? { region: own } : OTHERWISE[lower];
    // A quarter of the topics naming other countries and none this one:
    // the code is the provider's own ("CR" over Haiti and the Caribbean).
    // One stray topic in eighty ("UK| Ukraine") refutes nothing.
    return !named && hits > 0 && hits * 4 >= topics.length ? null : { region: own };
  }
  if (LANGUAGE_CODES.has(lower) || languages.has(lower)) return { language: lower };
  return null;
}

/**
 * @param {{ name: string, cats: { sub: string|null }[] }} group
 * @returns {Reading|null}
 */
function read(group) {
  const name = group.name.trim();
  if (/^[A-Za-z]{2,4}$/.test(name)) return readCode(name, group.cats.map((c) => c.sub));
  const pair = /^([A-Za-z]{2,3})\/([A-Za-z]{2,3})$/.exec(name);
  if (pair) {
    const first = readCode(pair[1], []);
    const also = readCode(pair[2], []);
    return first && also && 'region' in first ? { ...first, also } : null;
  }
  // A country's name as written first: the fold takes the ñ off "España".
  const region = regionOf(name);
  if (region) return { region };
  return named(fold(name)) || (sportsTopics(group.cats.map((c) => c.sub)) ? { term: 'sports' } : null);
}

/** @type {Map<string, ((reading: Reading) => string|null)>} */
const namers = new Map();

/**
 * A reading's name in a language, starting with a capital: a language's
 * name is a common noun in many languages ("kurdi"), and as a heading it
 * starts as the countries beside it do. Null where Intl has no name.
 * @param {Reading} reading
 * @param {string} tag the interface's language
 * @returns {string|null}
 */
function shown(reading, tag) {
  const table = 'term' in reading ? TERMS[reading.term] : 'region' in reading ? CONTINENTS[reading.region] : null;
  if (table) {
    const names = table;
    return names[tag] || names[tag.split('-')[0]] || names.en;
  }
  let namer = namers.get(tag);
  if (!namer) {
    try {
      const region = new Intl.DisplayNames([tag], { type: 'region', fallback: 'none' });
      const language = new Intl.DisplayNames([tag], { type: 'language', fallback: 'none' });
      const brief = new Intl.DisplayNames([tag], { type: 'region', style: 'short', fallback: 'none' });
      namer = (r) => {
        let label = null;
        try { label = 'region' in r ? (SHORT.has(r.region) ? brief : region).of(r.region) : 'language' in r ? language.of(r.language) : null; } catch { /* not a code Intl takes */ }
        return label ? label.charAt(0).toLocaleUpperCase(tag) + label.slice(1) : null;
      };
    } catch { namer = () => null; }
    namers.set(tag, namer);
  }
  return namer(reading);
}

/**
 * The groups' names as the sidebar shows them, by the name they are kept
 * under. A group that is no country and no language is not in the map, and
 * neither is one whose label another group already has ("Greece" and
 * "Greek" would both be "Kreikka": the second keeps its own name). Two
 * codes with a slash are both named: "PT/BR" is "Portugali / Brasilia".
 * @param {{ name: string, cats: { sub: string|null }[] }[]} groups
 * @param {string} tag the interface's language
 * @returns {Map<string, string>}
 */
export function groupLabels(groups, tag) {
  const out = new Map();
  const taken = new Set(groups.map((g) => g.name));
  const readings = groups.map((group) => ({ group, reading: read(group) }));
  // Countries first: of two groups after one label, the country has it.
  for (const wanted of ['region', 'language', 'term']) {
    for (const { group, reading } of readings) {
      if (!reading || !(wanted in reading)) continue;
      let label = shown(reading, tag);
      if ('also' in reading && label) {
        const second = shown(/** @type {Reading} */ (reading.also), tag);
        label = second ? `${label} / ${second}` : null;
      }
      if (!label || (label !== group.name && taken.has(label))) continue;
      taken.add(label);
      if (label !== group.name) out.set(group.name, label);
    }
  }
  // And a genre, of the groups that are none of those: "Kids", "Comedy".
  for (const { group, reading } of readings) {
    const label = reading ? null : said(group.name.trim(), tag);
    if (!label || taken.has(label)) continue;
    taken.add(label);
    out.set(group.name, label);
  }
  return out;
}

/**
 * A genre's English name in the interface's language (js/genres.js), or
 * null: for a name that is no genre, one written another way than the
 * table's English ("Documentaries", "Sci-Fi" stay as their list has them,
 * in English too), and where the language says it the same.
 * @param {string} name
 * @param {string} tag
 */
function said(name, tag) {
  const english = genreName(name, 'en');
  if (english.toLowerCase() !== name.toLowerCase()) return null;
  const label = genreName(name, tag.split('-')[0]);
  return label !== english ? label : null;
}

/**
 * A topic's name as its chip says it: in the interface's language where
 * it is one of the words above or a genre ("Kids" under "Animation",
 * "Sports" under a country), and otherwise the provider's own, tidied. A
 * word of two letters is a code, which only a group's topics can tell.
 * @param {string} name the topic, as buildGroups cut it from its category
 * @param {'live'|'movie'|'series'} type
 * @param {string} tag the interface's language
 */
export function topicName(name, type, tag) {
  const raw = String(name ?? '').trim();
  const term = raw.length > 2 ? TERM_OF[fold(raw)] : null;
  return (term ? shown({ term }, tag) : raw && said(raw, tag)) || presentTopic(raw, type);
}

/* ---------------------------------------------------------- adult content */

/** Whether a group is the adult one, however a list writes it ("For Adults", "XXX", "Adult"). */
export const isAdultGroup = (name) => TERM_OF[fold(String(name ?? ''))] === 'adults';

/**
 * The mark of adult content, as the viewer's country writes an age limit:
 * "K18" in Finnish, "18+" everywhere else.
 * @param {string} tag the interface's language
 */
export const ageMark = (tag) => (String(tag).toLowerCase().startsWith('fi') ? 'K18' : '18+');

/* ------------------------------------------ the countries inside a group */

// A group that is no country ("8K", one category of several hundred channels) still
// says each channel's country, in front of its name: "FR: Quay Sport",
// "GR: Nova Sports". Those codes are the group's topics then: a chip each,
// named as the countries in the sidebar are, and under a chip the code is
// off the names, as every row carries it (nameCleaner in name.js). They
// are not what the channels are grouped by: measured on one long list, 40 % of the names began with their group's code, 25 % with a
// word that is no country at all ("PRIME:", "NEXT |") and 35 % with none.

// The tag in front of a name: letters only, closed by a colon or a bar.
const NAME_TAG = /^\s*\|?\s*([A-Za-z]{2,4})\s*[:|]/;

/** What a topic made of a code is kept as in the view and the address. */
const CODE_TOPIC = 'code:';

/** @param {string|null|undefined} name @returns {string|null} "FR" for "FR: Quay Sport" */
export function tagCode(name) {
  const m = NAME_TAG.exec(String(name || ''));
  return m ? m[1].toUpperCase() : null;
}

/** @param {unknown} topic @returns {string|null} the code of a topic made of one, "FR" for "code:FR" */
export function topicCode(topic) {
  return typeof topic === 'string' && topic.startsWith(CODE_TOPIC) ? topic.slice(CODE_TOPIC.length) : null;
}

/**
 * A code's country or language in the interface's language, or null for
 * a code that is neither ("PRIME", "TS").
 * @param {string} code
 * @param {string} tag
 * @returns {string|null}
 */
export function codeLabel(code, tag) {
  const reading = readCode(code, []);
  return reading ? shown(reading, tag) : null;
}

/**
 * The countries a list's names begin with, as topics in alphabetical
 * order, as the provider's own topics are; null unless most of the names carry one and there are at least
 * two to choose between (under "Finland" every name says "FI:", and a
 * single chip would filter nothing).
 * @param {{ n?: string }[]} items
 * @param {string} tag the interface's language
 * @returns {{ id: string, code: string, label: string, count: number }[] | null}
 */
export function codeTopics(items, tag) {
  const counts = new Map();
  for (const item of items) {
    const code = tagCode(item.n);
    if (code) counts.set(code, (counts.get(code) || 0) + 1);
  }
  const topics = [];
  let covered = 0;
  for (const [code, count] of counts) {
    const label = codeLabel(code, tag);
    if (!label) continue;
    topics.push({ id: CODE_TOPIC + code, code, label, count });
    covered += count;
  }
  if (topics.length < 2 || covered * 2 <= items.length) return null;
  return topics.sort((a, b) => a.label.localeCompare(b.label, tag));
}

/* --------------------------------------------- the tags inside a group */

// A group of films or series that is one category may still file its
// titles by more than one tag: "XXX - …" and "XXX-RETRO - …" under adult
// films. The tags are its topics then, as the countries are a channel
// group's above: the tag every other one begins with is the general one,
// and the others are named by what they add to it ("Retro").

const TAG_TOPIC = 'tag:';

/** @param {unknown} topic @returns {string|null} the tag of a topic made of one, "XXX-RETRO" for "tag:XXX-RETRO" */
export function topicTag(topic) {
  return typeof topic === 'string' && topic.startsWith(TAG_TOPIC) ? topic.slice(TAG_TOPIC.length) : null;
}

/**
 * The tags a list's titles are filed by, as topics: the general one
 * first, then the others in alphabetical order; null unless most titles
 * carry a tag and there are at least two tags of two titles or more.
 * @param {{ n?: string }[]} items
 * @param {string} general what the general topic is called ("General")
 * @param {string} tag the interface's language
 * @returns {{ id: string, tag: string, label: string, count: number }[] | null}
 */
export function tagTopics(items, general, tag) {
  const counts = new Map();
  let tagged = 0;
  for (const item of items) {
    const filed = filedTag(item.n);
    if (!filed) continue;
    tagged++;
    counts.set(filed, (counts.get(filed) || 0) + 1);
  }
  const tags = [...counts].filter(([, count]) => count >= 2).map(([filed]) => filed);
  if (tags.length < 2 || tagged * 2 <= items.length) return null;
  const base = tags.find((one) => tags.every((other) => other === one || other.startsWith(`${one}-`)));
  const label = (filed) => (!base ? filed : filed === base ? general : present(filed.slice(base.length + 1).replace(/-/g, ' ')));
  return tags.map((filed) => ({ id: TAG_TOPIC + filed, tag: filed, label: label(filed), count: counts.get(filed) }))
    .sort((a, b) => (a.tag === base ? -1 : b.tag === base ? 1 : a.label.localeCompare(b.label, tag)));
}
