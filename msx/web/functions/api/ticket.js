// Account token → short-lived relay ticket. The account token itself never appears in a URL.
import { json, fail, makeTicket } from "../_lib/common.js";

export async function onRequestPost({ request, env }) {
  const auth = request.headers.get("Authorization") || "";
  if (!/^Bearer [A-Za-z0-9_-]{20,100}$/.test(auth)) return fail(401, "unauthorized");
  const r = await env.API.fetch("https://yaiplayer-api.internal/v1/account", { headers: { Authorization: auth } });
  if (!r.ok) return fail(r.status === 403 ? 403 : 401, "unauthorized");
  const acc = await r.json();
  const id = acc.id || (acc.account && acc.account.id) || acc.login || auth;
  return json(await makeTicket(env, id));
}
