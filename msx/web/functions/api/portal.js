// Stalker/Ministra portal call for a signed-in account. Same requests as the Android client (StalkerClient.kt).
import { json, fail, readTicket, tooFast, safeTarget, fetchChecked } from "../_lib/common.js";

const MAG = "Mozilla/5.0 (QtEmbedded; U; Linux; C) AppleWebKit/533.3 (KHTML, like Gecko) MAG200 stbapp ver: 4 rev: 2721 Safari/533.3";
const ACTIONS = {
  stb: ["handshake", "do_auth", "get_profile"],
  account_info: ["get_main_info"],
  itv: ["get_genres", "get_all_channels", "get_ordered_list", "create_link", "get_short_epg"],
  vod: ["get_categories", "get_ordered_list", "create_link"],
  series: ["get_categories", "get_ordered_list"],
  epg: ["get_simple_data_table"],
  tv_archive: ["create_link"]
};

export async function onRequestPost({ request, env }) {
  const sub = await readTicket(env, request.headers.get("X-Ticket"));
  if (!sub) return fail(401, "ticket");
  if (tooFast("p" + sub, 240)) return fail(429, "too_fast");
  const b = await request.json().catch(() => null);
  if (!b || !b.params) return fail(400, "bad_request");
  const { type, action } = b.params;
  if (!Object.hasOwn(ACTIONS, type) || !ACTIONS[type].includes(action)) return fail(400, "bad_action");
  if (!/^([0-9A-F]{2}:){5}[0-9A-F]{2}$/i.test(b.mac || "")) return fail(400, "bad_mac");
  const self = new URL(request.url).hostname;
  const base = safeTarget(b.api, self);
  if (!base || !/\.php$/i.test(base.pathname)) return fail(400, "bad_url");
  base.search = "";
  for (const k of Object.keys(b.params)) base.searchParams.set(k, String(b.params[k]));
  base.searchParams.set("JsHttpRequest", "1-xml");
  const headers = {
    "User-Agent": MAG,
    "X-User-Agent": "Model: MAG250; Link: WiFi",
    Cookie: "mac=" + encodeURIComponent(b.mac.toUpperCase()) + "; stb_lang=ru; timezone=" + String(b.tz || "Europe/Berlin").replace(/[^\w/+-]/g, ""),
    Referer: base.origin + "/c/"
  };
  if (b.token) headers.Authorization = "Bearer " + String(b.token).replace(/[\r\n]/g, "");
  try {
    const { res, url } = await fetchChecked(base, { headers }, self);
    if (!res.ok) return fail(502, "portal_" + res.status);
    const text = await res.text();
    let data;
    try { data = JSON.parse(text); } catch { return fail(502, /authorization failed/i.test(text) ? "portal_refused" : "portal_answer"); }
    return json({ js: data.js === undefined ? null : data.js, api: url.origin + url.pathname });
  } catch { return fail(502, "upstream"); }
}
