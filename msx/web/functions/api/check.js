// The stream gateway asks here whether a ticket is genuine, so the key itself never leaves Cloudflare.
import { fail, json, readTicket } from "../_lib/common.js";

export async function onRequestGet({ request, env }) {
  return (await readTicket(env, request.headers.get("X-Ticket"))) ? json({ ok: true }) : fail(401, "ticket");
}
