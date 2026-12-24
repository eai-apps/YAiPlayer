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
  stalker: "Пришлите одним сообщением, каждое с новой строки: адрес портала и MAC. Третьей строкой можно добавить название.\nПример:\n<code>http://адрес/c/\n00:1A:79:12:34:56\nПортал</code>",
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

// ---------- pure pieces (tested in test.mjs) ----------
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

/** @param t {send, show, ack, api, setState} from worker.js */
export function cabinet(env, t) {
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

  async function home(q, chat, uid) {
    const a = await call(uid, "GET", "/account");
    const n = (pid) => a.sources.filter((s) => s.profileId === pid && !s.replaces).length;
    return say(q, chat, `👤 <b>${esc(a.login)}</b>\nПрофилей: ${a.profiles.length} · плейлистов: ${a.sources.filter((s) => !s.replaces).length} · устройств: ${a.devices.length}\n\nВыберите профиль:`, kb(
      ...a.profiles.map((p) => [B(`${p.isMain ? "⭐" : "👤"} ${cut(p.name)} (${n(p.id)})`, `c:p:${p.id}`)]),
      [B("➕ Новый профиль", "c:pn")],
      [B("📱 Устройства", "c:dev"), B("🔑 Новый пароль", "c:pw")],
      [B("🔗 Отвязать Telegram", "c:un")],
      MENU));
  }

  async function profile(q, chat, uid, pid) {
    const a = await call(uid, "GET", "/account");
    const p = a.profiles.find((x) => x.id === pid);
    if (!p) return home(q, chat, uid);
    const list = a.sources.filter((s) => s.profileId === pid && !s.replaces);
    const wait = list.some((s) => s.pending) ? "\n\n⏳ — появится на приставке и телефоне, когда приложение откроется и синхронизируется (обычно до 5 минут)." : "";
    return say(q, chat, `${p.isMain ? "⭐" : "👤"} <b>${esc(p.name)}</b>\n${list.length ? "Плейлисты и порталы:" : "Здесь пока нет плейлистов."}${wait}`, kb(
      ...list.map((s) => [B(`${s.pending ? "⏳" : ICON[s.type] || "📄"} ${cut(s.name)}`, `c:s:${s.id}`)]),
      [B("➕ Добавить плейлист", `c:add:${pid}`)],
      p.isMain ? [B("✏️ Название", `c:pr:${pid}`)] : [B("✏️ Название", `c:pr:${pid}`), B("🗑 Удалить", `c:pd:${pid}`)],
      HOME));
  }

  async function source(q, chat, uid, id) {
    const a = await call(uid, "GET", "/account");
    const s = a.sources.find((x) => x.id === id);
    if (!s) return home(q, chat, uid);
    const owner = a.profiles.find((p) => p.id === s.profileId);
    const fresh = a.sources.some((x) => x.replaces === id);
    return say(q, chat, `${ICON[s.type] || "📄"} <b>${esc(s.name)}</b>\n${TYPE[s.type] || ""}${owner ? `\nПрофиль: ${esc(owner.name)}` : ""}${s.pending ? "\n⏳ Ждёт синхронизации с устройством" : fresh ? "\n⏳ Новый адрес ждёт синхронизации с устройством" : ""}\n\nАдрес и пароль хранятся зашифрованными, показать их здесь нельзя.`, kb(
      ...(s.pending ? [] : [[B(s.type === "xtream" ? "🔗 Изменить адрес и пароль" : s.type === "stalker" ? "🔗 Изменить адрес и MAC" : "🔗 Изменить ссылку", `c:sa:${id}`)]]),
      ...(a.profiles.length > 1 ? [[B("👥 В другой профиль", `c:mv:${id}`)]] : []),
      [B("✏️ Название", `c:sr:${id}`), B("🗑 Удалить", `c:sd:${id}`)], [B("⬅️ К профилю", `c:p:${s.profileId}`)]));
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
    if (cmd === "s") return source(q, chat, uid, id);
    if (cmd === "dev") return devices(q, chat, uid);
    if (cmd === "pn") return ask(q, uid, { a: "c", do: "pn" }, "Пришлите имя нового профиля.", "c:home");
    if (cmd === "pr") return ask(q, uid, { a: "c", do: "pr", id }, "Пришлите новое имя профиля.", `c:p:${id}`);
    if (cmd === "sr") return ask(q, uid, { a: "c", do: "sr", id }, "Пришлите новое название плейлиста.", `c:s:${id}`);
    if (cmd === "add") return t.show(env, q, "Что добавить?", kb(
      [B(`${ICON.m3u} Ссылка M3U`, `c:at:${id}:m3u`)], [B(`${ICON.xtream} Xtream (адрес, логин, пароль)`, `c:at:${id}:xtream`)], [B(`${ICON.stalker} Портал Stalker (адрес, MAC)`, `c:at:${id}:stalker`)],
      [B("⬅️ К профилю", `c:p:${id}`)]));
    if (cmd === "at" && ASK[extra]) return ask(q, uid, { a: "c", do: "add", id, type: extra },
      `${ICON[extra]} <b>${TYPE[extra]}</b>\n\n${ASK[extra]}\n\n🔒 Сообщение я сразу удалю из чата, данные зашифрую — прочитать их сможет только ваше устройство.`, `c:p:${id}`);
    if (cmd === "sa") {
      const s = (await call(uid, "GET", "/account")).sources.find((x) => x.id === id);
      if (!s || !ASK[s.type]) return home(q, chat, uid);
      return ask(q, uid, { a: "c", do: "sa", id, pid: s.profileId, type: s.type },
        `🔗 <b>${esc(s.name)}</b> — новый адрес\n\n${ASK[s.type]}\n\nНазвание, избранное и история останутся прежними.\n🔒 Сообщение я сразу удалю из чата, данные зашифрую.`, `c:s:${id}`);
    }
    // Two ids do not fit into a button (64 bytes): the profile goes by the start of its id.
    if (cmd === "mv") {
      const a = await call(uid, "GET", "/account");
      const s = a.sources.find((x) => x.id === id);
      if (!s) return home(q, chat, uid);
      return t.show(env, q, `👥 В какой профиль перенести <b>${esc(s.name)}</b>?`, kb(
        ...a.profiles.filter((p) => p.id !== s.profileId).map((p) => [B(`${p.isMain ? "⭐" : "👤"} ${cut(p.name)}`, `c:mt:${id}:${p.id.slice(0, 12)}`)]),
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
      await t.setState(env, uid, null);
      try { return await run(q, chat, uid, q.data); } catch (e) { return fail(q, chat, e); }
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
