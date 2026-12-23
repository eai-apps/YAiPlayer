// Same-origin door to the account API. Only what the TV client needs; admin paths are not reachable here.
import { fail } from "../../_lib/common.js";

const ALLOW = [
  ["GET", /^health$/], ["POST", /^auth\/login$/], ["POST", /^auth\/logout$/],
  ["POST", /^pair\/(start|poll)$/], ["GET", /^(account|keys|profiles|sync)$/]
];

export async function onRequest({ request, env, params }) {
  const path = [].concat(params.path || []).join("/");
  if (!ALLOW.some(([m, re]) => m === request.method && re.test(path))) return fail(404, "not_found");
  const src = new URL(request.url);
  const headers = new Headers();
  for (const h of ["Authorization", "Content-Type", "X-YAi-Client", "CF-Connecting-IP", "User-Agent"]) {
    const v = request.headers.get(h);
    if (v) headers.set(h, v);
  }
  const init = { method: request.method, headers };
  if (request.method !== "GET") init.body = await request.text();
  const res = await env.API.fetch("https://yaiplayer-api.internal/v1/" + path + src.search, init);
  return new Response(res.body, { status: res.status, headers: { "Content-Type": res.headers.get("Content-Type") || "application/json", "Cache-Control": "no-store" } });
}
