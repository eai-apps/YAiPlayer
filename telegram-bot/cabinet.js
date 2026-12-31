// Telegram as the second cabinet (owner 24.12, HANDOFF п.259–261; contract: yai-cloud docs/SYNC_API.md §15).
// Everything is buttons. The account server is reached through the service binding API (entrypoint BotApi) — no shared
// secret, no public address. A playlist's address, login, password or MAC is sealed here with the account's public key,
// the message is deleted from the chat, and nothing of it is stored or logged: the bot can write secrets, not read them.
const SITE = "https://yaiplayer.pages.dev";
const esc = (s) => String(s ?? "").replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;");
const B = (text, data) => ({ text, callback_data: data });
const kb = (...rows) => ({ inline_keyboard: rows });
const cut = (s, n = 34) => (String(s).length > n ? `${String(s).slice(0, n - 1)}…` : String(s));

const ICON = { m3u: "📄", xtream: "🔐", stalker: "📡" };
const TYPE = { m3u: "Плейлист M3U", xtream: "Xtream", stalker: "Портал Stalker" };
const DEVICE = { tv: "📺", phone: "📱", web: "🌐" };

const ASK = {
  m3u: "Пришлите ссылку на плейлист (начинается с http).\n\nНа второй строке можно написать название.\nПример:\n<code>http://адрес/playlist.m3u8\nДомашний</code>",
  xtream: "Пришлите одним сообщением, каждое с новой строки: адрес, логин, пароль. Четвёртой строкой можно добавить название.\nПример:\n<code>http://адрес:8080\nлогин\nпароль\nДомашний</code>",
  stalker: "<b>Шаг 1 из 5.</b> Пришлите адрес портала.\nПример:\n<code>http://адрес/c/</code>",
};
const ERR = {
  not_linked: "Этот Telegram пока не привязан к аккаунту.",
  linked_elsewhere: "Этот Telegram уже привязан к другому аккаунту. Сначала отвяжите его там.",
  not_found: "Запрос устарел или уже использован. Начните заново на устройстве.",
  account_blocked: "Аккаунт заблокирован.",
  profile_limit: "Больше 20 профилей добавить нельзя.",
  source_limit: "Слишком много плейлистов в аккаунте.",
  main_profile: "Главный профиль удалить нельзя.",
  no_password: "У этого аккаунта нет логина и пароля.",
  last_identity: "Это единственный способ входа, отвязать его нельзя.",
};

// ---------- pure pieces ----------
const hex = (n) => [...crypto.getRandomValues(new Uint8Array(n))].map((b) => b.toString(16).padStart(2, "0")).join("").toUpperCase();
/** A set-top box MAC (MAG prefix), a serial number and a device ID, all random. */
export const newMac = () => `00:1A:79:${hex(3).match(/../g).join(":")}`;
export const newIds = () => { const deviceId = hex(32); return { serial: hex(7).slice(0, 13), deviceId, deviceId2: deviceId }; };

/** One step of the Stalker portal dialogue: [data] is what was collected so far, [text] the answer. */
export function stalkerStep(step, data, text) {
  const l = String(text || "").split(/\r?\n/).map((x) => x.trim()).filter(Boolean);
  if (step === "url") {
    let u;
    try { u = new URL(l[0]); } catch { return { error: "Нужен адрес портала, который начинается с http:// или https://." }; }
    if (!/^https?:$/.test(u.protocol)) return { error: "Адрес должен начинаться с http:// или https://." };
    return { step: "mac", data: { ...data, url: l[0] } };
  }
  if (step === "mac") {
    const mac = (l[0] || "").toUpperCase().replace(/-/g, ":");
    if (!/^([0-9A-F]{2}:){5}[0-9A-F]{2}$/.test(mac)) return { error: "MAC выглядит так: 00:1A:79:12:34:56." };
    return { step: "ids", data: { ...data, mac } };
  }
  if (step === "ids") {
    if (!l.length) return { error: "Пришлите серийный номер или нажмите кнопку." };
    const [serial, deviceId, deviceId2] = l;
    return { step: "login", data: { ...data, serial, ...(deviceId ? { deviceId, deviceId2: deviceId2 || deviceId } : {}) } };
  }
  if (step === "login") {
    if (l.length < 2) return { error: "Нужны две строки: логин и пароль." };
    return { step: "name", data: { ...data, username: l[0], password: l[1] } };
  }
  return { step: "done", data: { ...data, name: cut(l[0] || new URL(data.url).hostname, 80) } };
}

/** Favourite channel names by playlist, as messages that fit Telegram. */
export function favLines(sources, items) {
  const blocks = sources.map((s) => ({ s, list: items.filter((i) => i.source === s.id && i.name) })).filter((x) => x.list.length);
  let out = "", left = 0;
  for (const { s, list } of blocks) {
    let head = `\n\n📄 <b>${esc(s.name)}</b> (${list.length})`;
    for (const i of list) {
      const line = `${head}\n• ${esc(cut(i.name, 60))}`;
      if (out.length + line.length > 3600) { left++; continue; }
      out += line;
      head = "";
    }
  }
  return `${out}${left ? `\n\n…и ещё ${left}. Полный список — в кабинете на сайте.` : ""}`.trim();
}

/** Reads what the person sent. Returns {url, name, secret} or {error}. */
export function parseSource(type, text) {
  const l = String(text || "").split(/\r?\n/).map((x) => x.trim()).filter(Boolean);
  let u;
  try { u = new URL(l[0]); } catch { return { error: "Первая строка должна быть адресом, который начинается с http:// или https://." }; }
  if (!/^https?:$/.test(u.protocol)) return { error: "Адрес должен начинаться с http:// или https://." };
  const name = (i) => cut(l[i] || u.hostname, 80);
  if (type === "m3u") return { name: name(1), secret: { url: l[0] } };
  if (type === "xtream") {
    if (l.length < 3) return { error: "Нужны три строки: адрес, логин, пароль." };
    return { url: u.origin, name: name(3), secret: { username: l[1], password: l[2] } };
  }
  const mac = (l[1] || "").toUpperCase().replace(/-/g, ":");
  if (!/^([0-9A-F]{2}:){5}[0-9A-F]{2}$/.test(mac)) return { error: "Второй строкой нужен MAC, например 00:1A:79:12:34:56." };
  return { url: l[0], name: name(2), secret: { mac } };
}

const enc = new TextEncoder();
const b64u = (b) => btoa(String.fromCharCode(...b)).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
const unb64u = (s) => Uint8Array.from(atob(s.replace(/-/g, "+").replace(/_/g, "/")), (c) => c.charCodeAt(0));

/** ephPub65 | iv12 | AES-GCM(HKDF-SHA256(ECDH(eph, account public key), salt ∅, "yai-inbox-v1"), JSON). */
export async function seal(publicKey, obj) {
  const s = crypto.subtle, ec = { name: "ECDH", namedCurve: "P-256" };
  const pub = await s.importKey("raw", unb64u(publicKey), ec, false, []);
  const eph = await s.generateKey(ec, true, ["deriveBits"]);
  const shared = await s.deriveBits({ name: "ECDH", public: pub }, eph.privateKey, 256);
  const hk = await s.importKey("raw", shared, "HKDF", false, ["deriveKey"]);
  const key = await s.deriveKey({ name: "HKDF", hash: "SHA-256", salt: new Uint8Array(0), info: enc.encode("yai-inbox-v1") }, hk, { name: "AES-GCM", length: 256 }, false, ["encrypt"]);
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const parts = [new Uint8Array(await s.exportKey("raw", eph.publicKey)), iv, new Uint8Array(await s.encrypt({ name: "AES-GCM", iv }, key, enc.encode(JSON.stringify(obj))))];
  const out = new Uint8Array(parts.reduce((n, p) => n + p.length, 0));
  let o = 0;
  for (const p of parts) { out.set(p, o); o += p.length; }
  return b64u(out);
}

const ago = (ms) => {
  const m = Math.round((Date.now() - ms) / 60000);
  return m < 90 ? "недавно" : m < 48 * 60 ? `${Math.round(m / 60)} ч назад` : `${Math.round(m / 1440)} дн. назад`;
};

/** @param t {send, show, ack, api, setState, getState} from worker.js */
export function cabinet(env, t) {
  // The Stalker dialogue needs several messages: what was answered waits sealed with the bot's own key, 15 minutes at most.
  const stateKey = async () => crypto.subtle.importKey("raw", await crypto.subtle.digest("SHA-256", enc.encode(`yai-bot-state:${env.BOT_TOKEN}`)), "AES-GCM", false, ["encrypt", "decrypt"]);
  async function hide(obj) {
    const iv = crypto.getRandomValues(new Uint8Array(12));
    return `${b64u(iv)}.${b64u(new Uint8Array(await crypto.subtle.encrypt({ name: "AES-GCM", iv }, await stateKey(), enc.encode(JSON.stringify(obj)))))}`;
  }
  async function unhide(s) {
    const [iv, body] = String(s).split(".");
    return JSON.parse(new TextDecoder().decode(await crypto.subtle.decrypt({ name: "AES-GCM", iv: unb64u(iv) }, await stateKey(), unb64u(body))));
  }

  async function call(uid, method, path, body) {
    const r = await env.API.fetch(`https://api/v1/bot${path}`, {
      method, headers: { "content-type": "application/json", "x-telegram-id": String(uid) }, body: body === undefined ? undefined : JSON.stringify(body),
    });
    const j = await r.json().catch(() => ({}));
    if (!r.ok) throw Object.assign(new Error(j?.error?.code || "server_error"), { code: j?.error?.code || "server_error" });
    return j;
  }
  const say = (q, chat, text, k) => (q ? t.show(env, q, text, k) : t.send(env, chat, text, k));
  const MENU = [B("⬅️ Меню", "n:root")];
  const HOME = [B("⬅️ Мой аккаунт", "c:home")];

  const notLinked = (q, chat) => say(q, chat,
    "👤 <b>Мой аккаунт</b>\n\nПривяжите Telegram к аккаунту YAiPlayer — и здесь можно будет добавлять плейлисты, управлять профилями и устройствами, входить без пароля и восстановить доступ, если забудете его.\n\n"
    + "<b>Как привязать</b>\n• На сайте: войдите в кабинет → «Привязать Telegram».\n• На приставке или телефоне: «Ваш аккаунт» → «Привязать Telegram».\n\nНет аккаунта? Создайте его на сайте или в приложении.",
    kb([{ text: "🌐 Открыть кабинет на сайте", url: `${SITE}/#/account` }], MENU));

  async function fail(q, chat, e) {
    if (e.code === "not_linked") return notLinked(q, chat);
    if (!ERR[e.code]) console.log("cabinet error", e.code || e.name);
    return say(q, chat, `⚠️ ${ERR[e.code] || "Сервер не ответил. Попробуйте ещё раз чуть позже."}`, kb(HOME, MENU));
  }

  const favs = (p) => p.sources.reduce((n, x) => n + x.favorites, 0);
  const short = (id) => id.slice(0, 12); // two ids do not fit into a button (64 bytes)
  const byShort = (a, x) => { const l = a.profiles.filter((p) => x && p.id.startsWith(x)); return l.length === 1 ? l[0] : null; };

  async function home(q, chat, uid) {
    const a = await call(uid, "GET", "/account");
    const mixed = a.profiles.some((p) => p.suggest.length);
    return say(q, chat, `👤 <b>${esc(a.login)}</b>\nПрофилей: ${a.profiles.length} · плейлистов: ${a.sources.filter((s) => !s.replaces).length} · устройств: ${a.devices.length}\n\nВ скобках — сколько плейлистов у профиля, ⭐ — сколько в избранном.${
      mixed ? "\n\n⚠️ Некоторые профили видят все плейлисты сразу. Нажмите «✨ Разложить по профилям», и у каждого останется свой." : ""}\n\nВыберите профиль:`, kb(
      ...(mixed ? [[B("✨ Разложить по профилям", "c:ar")]] : []),
      ...a.profiles.map((p) => [B(`${p.isMain ? "👑" : "👤"} ${cut(p.name)} (${p.sources.length})${favs(p) ? ` ⭐${favs(p)}` : ""}`, `c:p:${p.id}`)]),
      [B("➕ Новый профиль", "c:pn")],
      [B("📱 Устройства", "c:dev"), B("🔑 Новый пароль", "c:pw")],
      [B("🔗 Отвязать Telegram", "c:un")],
      MENU));
  }

  async function profile(q, chat, uid, pid) {
    const a = await call(uid, "GET", "/account");
    const p = a.profiles.find((x) => x.id === pid);
    if (!p) return home(q, chat, uid);
    const list = p.sources.map((x) => ({ ...a.sources.find((s) => s.id === x.id), favorites: x.favorites }));
    const others = a.sources.some((s) => s.profileId !== pid && !s.replaces);
    const lines = list.map((s) => `${ICON[s.type] || "📄"} <b>${esc(s.name)}</b>${s.favorites ? ` · ⭐ ${s.favorites}` : ""}`).join("\n");
    const wait = list.some((s) => s.pending) ? "\n\n⏳ — появится на приставке и телефоне, когда приложение откроется и синхронизируется (обычно до 5 минут)." : "";
    const all = p.all ? "\n\nСейчас этот профиль видит все плейлисты главного. Чтобы оставить только нужные, нажмите «☑️ Выбрать плейлисты»." : "";
    return say(q, chat, `${p.isMain ? "👑" : "👤"} <b>${esc(p.name)}</b>\n${list.length ? `${lines}\n\nВ избранном: ${favs(p)}` : "Здесь пока нет плейлистов."}${all}${wait}`, kb(
      ...list.map((s) => [B(`${s.pending ? "⏳" : ICON[s.type] || "📄"} ${cut(s.name)}`, `c:s:${s.id}:${short(pid)}`)]),
      ...(others && !p.isMain ? [[B("☑️ Выбрать плейлисты", `c:pk:${pid}`)]] : []),
      ...(favs(p) ? [[B(`⭐ Избранные каналы (${favs(p)})`, `c:fv:${pid}`)]] : []),
      [B("➕ Добавить плейлист", `c:add:${pid}`)],
      p.isMain ? [B("✏️ Название", `c:pr:${pid}`)] : [B("✏️ Название", `c:pr:${pid}`), B("🗑 Удалить", `c:pd:${pid}`)],
      HOME));
  }

  /** Playlists of the other profiles, each with a tick: what this profile shows. */
  async function pick(q, chat, uid, p, a) {
    const on = new Set(p.sources.map((x) => x.id));
    const list = a.sources.filter((s) => s.profileId !== p.id && !s.replaces);
    return say(q, chat, `☑️ <b>${esc(p.name)}</b>\nКакие плейлисты показывать в этом профиле? Нажмите, чтобы включить или выключить. В других профилях ничего не изменится.`, kb(
      ...list.map((s) => [B(`${on.has(s.id) ? "✅" : "▫️"} ${cut(s.name)}`, `c:tg:${s.id}:${short(p.id)}`)]),
      [B("⬅️ Готово", `c:p:${p.id}`)]));
  }
  const foreign = (a, p) => p.sources.map((x) => x.id).filter((id) => a.sources.find((s) => s.id === id)?.profileId !== p.id);

  async function source(q, chat, uid, id, inProfile) {
    const a = await call(uid, "GET", "/account");
    const s = a.sources.find((x) => x.id === id);
    if (!s) return home(q, chat, uid);
    const owner = a.profiles.find((p) => p.id === s.profileId);
    const here = byShort(a, inProfile) || owner;
    const fresh = a.sources.some((x) => x.replaces === id);
    const fav = here?.sources.find((x) => x.id === id)?.favorites || 0;
    const users = a.profiles.filter((p) => p.sources.some((x) => x.id === id)).map((p) => esc(p.name)).join(", ");
    // The M3U address, logins and MACs are encrypted for the person's own devices: a page inside Telegram opens them there.
    const link = chat > 0 ? { text: "👁 Показать ссылку", web_app: { url: `${SITE}/?link=${id}` } } : { text: "👁 Показать ссылку", url: `${SITE}/?link=${id}` };
    return say(q, chat, `${ICON[s.type] || "📄"} <b>${esc(s.name)}</b>\n${TYPE[s.type] || ""}${s.url ? `\nАдрес: <code>${esc(s.url)}</code>` : ""}${s.epgUrl ? `\nТелепрограмма: <code>${esc(s.epgUrl)}</code>` : ""}\nПрофили: ${users || "—"}\n⭐ В избранном${here ? ` у «${esc(here.name)}»` : ""}: ${fav}${
      s.pending ? "\n⏳ Ждёт синхронизации с устройством" : fresh ? "\n⏳ Новый адрес ждёт синхронизации с устройством" : `\n\n«👁 Показать ссылку» откроет ${s.type === "m3u" ? "ссылку" : "логин, пароль или MAC"} прямо здесь, в Telegram. В первый раз понадобится пароль от аккаунта.`}`, kb(
      ...(s.pending ? [] : [[link], [B(s.type === "xtream" ? "🔗 Изменить адрес и пароль" : s.type === "stalker" ? "🔗 Изменить адрес и MAC" : "🔗 Изменить ссылку", `c:sa:${id}`)]]),
      ...(here && here.id !== s.profileId ? [[B(`🚫 Убрать из «${cut(here.name, 20)}»`, `c:rm:${id}:${short(here.id)}`)]] : []),
      ...(a.profiles.length > 1 && here?.id === s.profileId ? [[B("👥 В другой профиль", `c:mv:${id}`)]] : []),
      [B("✏️ Название", `c:sr:${id}`), B("🗑 Удалить", `c:sd:${id}`)], [B("⬅️ К профилю", `c:p:${here?.id || s.profileId}`)]));
  }

  async function favorites(q, chat, uid, pid) {
    const a = await call(uid, "GET", "/account");
    const p = a.profiles.find((x) => x.id === pid);
    if (!p) return home(q, chat, uid);
    const { items } = await call(uid, "GET", `/profiles/${pid}/favorites`);
    const list = favLines(a.sources, items);
    return say(q, chat, `⭐ <b>Избранное — ${esc(p.name)}</b>\n\n${list || "Пока пусто."}`, kb([B("⬅️ К профилю", `c:p:${pid}`)]));
  }

  // ----- Stalker portal, step by step -----
  const MORE = {
    mac: ["<b>Шаг 2 из 5. MAC-адрес.</b>\nПришлите свой (его выдал провайдер) или создайте новый.", [B("🎲 Создать MAC", "c:st:gm")]],
    ids: ["<b>Шаг 3 из 5. Серийный номер и ID устройства.</b>\nНужны не каждому порталу. Пришлите свои (с новой строки: серийный номер, Device ID, Device ID 2), создайте или пропустите.", [B("🎲 Создать", "c:st:gi"), B("⏭ Пропустить", "c:st:skip")]],
    login: ["<b>Шаг 4 из 5. Логин и пароль.</b>\nЕсли портал их требует, пришлите двумя строками: логин, затем пароль.", [B("⏭ Пропустить", "c:st:skip")]],
    name: ["<b>Шаг 5 из 5. Название.</b>\nПришлите название или пропустите.", [B("⏭ Пропустить", "c:st:skip")]],
  };
  const backTo = (st) => (st.do === "sa" ? `c:s:${st.id}` : `c:p:${st.id}`);
  async function next(q, chat, uid, st, step, data, note = "") {
    if (step === "done") return save(q, chat, uid, st, data);
    await t.setState(env, uid, { a: "c", do: st.do, id: st.id, pid: st.pid, type: "stalker", step, data: await hide(data) }, 900);
    const [text, buttons] = MORE[step];
    return say(q, chat, `${note}${text}`, kb(buttons, [B("Отмена", backTo(st))]));
  }
  const upload = async (uid, st, type, name, url, secret) => {
    const { publicKey } = await call(uid, "GET", "/account");
    if (!publicKey) return false;
    const edit = st.do === "sa";
    await call(uid, "POST", "/sources", { profileId: edit ? st.pid : st.id, type, name, url, sealed: await seal(publicKey, secret), ...(edit ? { replaces: st.id } : {}) });
    return true;
  };
  async function save(q, chat, uid, st, data) {
    const { url, name, ...secret } = data;
    const ok = await upload(uid, st, "stalker", name, url, secret);
    await t.setState(env, uid, null);
    if (!ok) return say(q, chat, "⚠️ У аккаунта ещё нет ключа. Один раз войдите в него на сайте или в приложении.", kb(HOME));
    const shown = [["MAC", secret.mac], ["Серийный номер", secret.serial], ["Device ID", secret.deviceId]].filter(([, v]) => v).map(([k, v]) => `${k}: <code>${esc(v)}</code>`).join("\n");
    return say(q, chat, `✅ Портал ${st.do === "sa" ? "изменён" : `«${esc(name)}» добавлен`}. На приставке и телефоне появится сам, когда приложение открыто.\n\n${shown}\n\nЕсли MAC создан здесь, сообщите его провайдеру: без этого портал не пустит.`,
      kb([B("⬅️ К профилю", `c:p:${st.do === "sa" ? st.pid : st.id}`)], MENU));
  }
  async function stalkerButton(q, chat, uid, st, what) {
    if (!st || st.type !== "stalker") return home(q, chat, uid);
    const data = await unhide(st.data);
    if (what === "gm" && st.step === "mac") { const mac = newMac(); return next(q, chat, uid, st, "ids", { ...data, mac }, `✅ MAC: <code>${mac}</code>\n\n`); }
    if (what === "gi" && st.step === "ids") {
      const ids = newIds();
      return next(q, chat, uid, st, "login", { ...data, ...ids }, `✅ Серийный номер: <code>${ids.serial}</code>\nDevice ID: <code>${ids.deviceId}</code>\n\n`);
    }
    if (what === "skip" && st.step === "ids") return next(q, chat, uid, st, "login", data);
    if (what === "skip" && st.step === "login") return next(q, chat, uid, st, "name", data);
    if (what === "skip" && st.step === "name") return save(q, chat, uid, st, stalkerStep("name", data, "").data);
    return next(q, chat, uid, st, st.step, data);
  }

  async function devices(q, chat, uid) {
    const a = await call(uid, "GET", "/account");
    return say(q, chat, `📱 <b>Устройства</b>\n${a.devices.length ? "Нажмите на устройство, чтобы выйти на нём из аккаунта:" : "Сейчас нигде не выполнен вход."}`, kb(
      ...a.devices.map((d) => [B(`${DEVICE[d.kind] || "📱"} ${cut(d.name, 26)} · ${ago(d.lastSeen)}`, `c:dd:${d.id}`)]), HOME));
  }

  const ask = async (q, uid, state, text, back) => { await t.setState(env, uid, state); return t.show(env, q, text, kb([B("Отмена", back)])); };
  const sure = (q, text, yes, back) => t.show(env, q, text, kb([B("🗑 Да", yes), B("Отмена", back)]));

  async function run(q, chat, uid, d) {
    const [, cmd, id, extra] = d.split(":");
    if (cmd === "home") return home(q, chat, uid);
    if (cmd === "p") return profile(q, chat, uid, id);
    if (cmd === "s") return source(q, chat, uid, id, extra);
    if (cmd === "pk" || cmd === "tg" || cmd === "rm") {
      const a = await call(uid, "GET", "/account");
      const p = cmd === "pk" ? a.profiles.find((x) => x.id === id) : byShort(a, extra);
      if (!p) return home(q, chat, uid);
      if (cmd === "pk") return pick(q, chat, uid, p, a);
      const now = foreign(a, p);
      const next = cmd === "rm" || now.includes(id) ? now.filter((x) => x !== id) : [...now, id];
      await call(uid, "PUT", `/profiles/${p.id}/sources`, { sources: next });
      if (cmd === "rm") return profile(q, chat, uid, p.id);
      const b = await call(uid, "GET", "/account");
      return pick(q, chat, uid, b.profiles.find((x) => x.id === p.id), b);
    }
    if (cmd === "ar" || cmd === "ary") {
      const a = await call(uid, "GET", "/account");
      const list = a.profiles.filter((p) => p.suggest.length);
      if (!list.length) return home(q, chat, uid);
      if (cmd === "ary") {
        for (const p of list) await call(uid, "PUT", `/profiles/${p.id}/sources`, { sources: p.suggest });
        return home(q, chat, uid);
      }
      const names = (p) => p.suggest.map((x) => esc(a.sources.find((s) => s.id === x)?.name || "—")).join(", ");
      const rest = a.profiles.filter((p) => p.all && !p.suggest.length).map((p) => esc(p.name));
      return t.show(env, q, `✨ <b>Разложить по профилям</b>\n\nПо избранному и истории видно, что где смотрят. Останется так:\n${list.map((p) => `👤 ${esc(p.name)} → <b>${names(p)}</b>`).join("\n")}${
        rest.length ? `\n\nБез изменений: ${rest.join(", ")} — там ещё ничего не смотрели, выберите плейлист сами.` : ""}\n\nСами плейлисты не удаляются, вернуть можно кнопкой «☑️ Выбрать плейлисты».`,
        kb([B("✅ Да, разложить", "c:ary"), B("Отмена", "c:home")]));
    }
    if (cmd === "dev") return devices(q, chat, uid);
    if (cmd === "pn") return ask(q, uid, { a: "c", do: "pn" }, "Пришлите имя нового профиля.", "c:home");
    if (cmd === "pr") return ask(q, uid, { a: "c", do: "pr", id }, "Пришлите новое имя профиля.", `c:p:${id}`);
    if (cmd === "sr") return ask(q, uid, { a: "c", do: "sr", id }, "Пришлите новое название плейлиста.", `c:s:${id}`);
    if (cmd === "add") return t.show(env, q, "Что добавить?", kb(
      [B(`${ICON.m3u} Ссылка M3U`, `c:at:${id}:m3u`)], [B(`${ICON.xtream} Xtream (адрес, логин, пароль)`, `c:at:${id}:xtream`)], [B(`${ICON.stalker} Портал Stalker (по шагам)`, `c:at:${id}:stalker`)],
      [B("⬅️ К профилю", `c:p:${id}`)]));
    if (cmd === "fv") return favorites(q, chat, uid, id);
    if (cmd === "at" && ASK[extra]) return ask(q, uid, { a: "c", do: "add", id, type: extra, ...(extra === "stalker" ? { step: "url", data: await hide({}) } : {}) },
      `${ICON[extra]} <b>${TYPE[extra]}</b>\n\n${ASK[extra]}\n\n🔒 Сообщение я сразу удалю из чата, данные зашифрую — прочитать их сможет только ваше устройство.`, `c:p:${id}`);
    if (cmd === "sa") {
      const s = (await call(uid, "GET", "/account")).sources.find((x) => x.id === id);
      if (!s || !ASK[s.type]) return home(q, chat, uid);
      return ask(q, uid, { a: "c", do: "sa", id, pid: s.profileId, type: s.type, ...(s.type === "stalker" ? { step: "url", data: await hide({}) } : {}) },
        `🔗 <b>${esc(s.name)}</b> — новый адрес\n\n${ASK[s.type]}\n\nНазвание, избранное и история останутся прежними.\n🔒 Сообщение я сразу удалю из чата, данные зашифрую.`, `c:s:${id}`);
    }
    if (cmd === "mv") {
      const a = await call(uid, "GET", "/account");
      const s = a.sources.find((x) => x.id === id);
      if (!s) return home(q, chat, uid);
      return t.show(env, q, `👥 В какой профиль перенести <b>${esc(s.name)}</b>?`, kb(
        ...a.profiles.filter((p) => p.id !== s.profileId).map((p) => [B(`${p.isMain ? "⭐" : "👤"} ${cut(p.name)}`, `c:mt:${id}:${short(p.id)}`)]),
        [B("Отмена", `c:s:${id}`)]));
    }
    if (cmd === "mt") {
      const to = (await call(uid, "GET", "/account")).profiles.filter((p) => extra && p.id.startsWith(extra));
      if (to.length !== 1) return source(q, chat, uid, id);
      await call(uid, "PATCH", `/sources/${id}`, { profileId: to[0].id });
      return source(q, chat, uid, id);
    }
    if (cmd === "pd") return sure(q, "Удалить профиль вместе с его плейлистами? Он исчезнет на всех устройствах.", `c:pdy:${id}`, `c:p:${id}`);
    if (cmd === "sd") return sure(q, "Удалить этот плейлист? Он исчезнет на всех устройствах.", `c:sdy:${id}`, `c:s:${id}`);
    if (cmd === "dd") return sure(q, "Выйти из аккаунта на этом устройстве? Профили и плейлисты аккаунта пропадут с него, в аккаунте они останутся.", `c:ddy:${id}`, "c:dev");
    if (cmd === "un") return sure(q, "Отвязать Telegram от аккаунта? Входить и восстанавливать доступ через бота будет нельзя, пока не привяжете снова.", "c:uny", "c:home");
    if (cmd === "pdy") { await call(uid, "DELETE", `/profiles/${id}`); return home(q, chat, uid); }
    if (cmd === "sdy") { await call(uid, "DELETE", `/sources/${id}`); return home(q, chat, uid); }
    if (cmd === "ddy") { await call(uid, "DELETE", `/devices/${id}`); return devices(q, chat, uid); }
    if (cmd === "uny") { await call(uid, "DELETE", "/link"); return t.show(env, q, "✅ Telegram отвязан от аккаунта.", kb(MENU)); }
    if (cmd === "pw") {
      const r = await call(uid, "POST", "/reset", {});
      return t.show(env, q, "🔑 <b>Новый пароль</b>\n\nОткройте ссылку и задайте новый пароль. Она работает один раз, 15 минут. Никому её не пересылайте.\n\nЧтобы открылись и сохранённые плейлисты, понадобится код восстановления или устройство, где вы уже вошли.",
        kb([{ text: "🔑 Задать новый пароль", url: r.url }], HOME));
    }
    if (cmd === "ry" || cmd === "rn") {
      const r = await call(uid, "POST", `/request/${id}`, { allow: cmd === "ry", username: q.from.username || "" });
      if (cmd === "rn") return t.show(env, q, "Хорошо, запрос отклонён.", kb(MENU));
      return t.show(env, q, `✅ Готово, аккаунт <b>${esc(r.login)}</b>. Вернитесь на устройство — оно продолжит само.`, kb([B("👤 Мой аккаунт", "c:home")], MENU));
    }
    return home(q, chat, uid);
  }

  return {
    /** The «👤 Мой аккаунт» button. */
    async open(q, chat, uid) { try { return await home(q, chat, uid); } catch (e) { return fail(q, chat, e); } },

    async onCallback(q) {
      const chat = q.message.chat.id, uid = q.from.id;
      await t.ack(env, q);
      const st = q.data.startsWith("c:st:") ? await t.getState(env, uid) : null;
      if (!st) await t.setState(env, uid, null);
      try { return q.data.startsWith("c:st:") ? await stalkerButton(q, chat, uid, st, q.data.slice(5)) : await run(q, chat, uid, q.data); } catch (e) { return fail(q, chat, e); }
    },

    /** /start auth_<code>: ask before anything happens — the link could have come from somebody else. */
    async onStart(chat, uid, code) {
      try {
        const r = await call(uid, "GET", `/request/${code}`);
        const dev = `${DEVICE[r.device.kind] || "📱"} <b>${esc(r.device.name)}</b>`;
        const text = {
          link: `Привязать этот Telegram к аккаунту <b>${esc(r.login)}</b>?\nЗапрос с устройства ${dev}.`,
          login: `Войти в аккаунт <b>${esc(r.login)}</b> на устройстве ${dev}?`,
          recover: `Задать новый пароль для аккаунта <b>${esc(r.login)}</b> на устройстве ${dev}?`,
        }[r.purpose];
        return await t.send(env, chat, `${text}\n\n⚠️ Нажимайте «Да», только если вы сами сейчас это начали.`, kb([B("✅ Да", `c:ry:${code}`), B("❌ Нет", `c:rn:${code}`)]));
      } catch (e) { return fail(null, chat, e); }
    },

    async onText(m, st) {
      const chat = m.chat.id, uid = m.from.id, text = (m.text || "").trim();
      const again = (msg) => t.send(env, chat, `⚠️ ${msg}\n\nПришлите ещё раз.`, kb([B("Отмена", st.do === "add" ? `c:p:${st.id}` : st.do === "sa" ? `c:s:${st.id}` : "c:home")]));
      try {
        if (st.do === "add" || st.do === "sa") {
          const edit = st.do === "sa";
          await t.api(env, "deleteMessage", { chat_id: chat, message_id: m.message_id });
          if (st.type === "stalker") {
            const data = await unhide(st.data);
            const r = stalkerStep(st.step, data, text);
            if (r.error) return t.send(env, chat, `⚠️ ${r.error}\n\nПришлите ещё раз.`, kb([B("Отмена", backTo(st))]));
            return await next(null, chat, uid, st, r.step, r.data);
          }
          const src = parseSource(st.type, text);
          if (src.error) return again(src.error);
          const { publicKey } = await call(uid, "GET", "/account");
          if (!publicKey) return again("У аккаунта ещё нет ключа. Один раз войдите в него на сайте или в приложении.");
          await call(uid, "POST", "/sources", {
            profileId: edit ? st.pid : st.id, type: st.type, name: src.name, url: src.url, sealed: await seal(publicKey, src.secret), ...(edit ? { replaces: st.id } : {}),
          });
          await t.setState(env, uid, null);
          if (edit) {
            await t.send(env, chat, "✅ Новый адрес принят. На приставке и телефоне обновится сам, когда приложение открыто.");
            return await source(null, chat, uid, st.id);
          }
          await t.send(env, chat, `✅ «${esc(src.name)}» добавлен. На приставке и телефоне появится сам, когда приложение открыто.`);
          return await profile(null, chat, uid, st.id);
        }
        if (!text) return again("Нужен текст.");
        const name = text.split("\n")[0].slice(0, 40);
        if (st.do === "pn") await call(uid, "POST", "/profiles", { name });
        if (st.do === "pr") await call(uid, "PATCH", `/profiles/${st.id}`, { name });
        if (st.do === "sr") await call(uid, "PATCH", `/sources/${st.id}`, { name });
        await t.setState(env, uid, null);
        if (st.do === "sr") return await source(null, chat, uid, st.id);
        return st.do === "pr" ? await profile(null, chat, uid, st.id) : await home(null, chat, uid);
      } catch (e) { await t.setState(env, uid, null); return fail(null, chat, e); }
    },
  };
}
