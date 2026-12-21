import { config } from "../app/config";

export interface StalkerSession {
  token: string;
  base: string;
}

function worker(path: string): string {
  return config.apiUrl.replace(/\/+$/, "") + path;
}

export async function stalkerHandshake(portal: string, mac: string, token?: string | null): Promise<StalkerSession> {
  var headers: { [k: string]: string } = { "Content-Type": "application/json" };
  if (token) headers["Authorization"] = "Bearer " + token;
  var res = await fetch(worker("/stalker/handshake"), {
    method: "POST",
    headers: headers,
    body: JSON.stringify({ url: portal, mac: mac })
  });
  if (!res.ok) throw new Error("stalker handshake " + res.status);
  var json = await res.json();
  return { token: json.token, base: portal };
}

export async function stalkerChannels(session: StalkerSession, accountToken?: string | null): Promise<any[]> {
  var headers: { [k: string]: string } = { "X-Stalker-Token": session.token };
  if (accountToken) headers["Authorization"] = "Bearer " + accountToken;
  var res = await fetch(worker("/stalker/channels"), { headers: headers });
  if (!res.ok) throw new Error("stalker channels " + res.status);
  var json = await res.json();
  return json.channels || json || [];
}

export async function stalkerVod(session: StalkerSession, accountToken?: string | null): Promise<any[]> {
  var headers: { [k: string]: string } = { "X-Stalker-Token": session.token };
  if (accountToken) headers["Authorization"] = "Bearer " + accountToken;
  var res = await fetch(worker("/stalker/vod"), { headers: headers });
  if (!res.ok) throw new Error("stalker vod " + res.status);
  var json = await res.json();
  return json.items || json || [];
}

export async function stalkerLink(session: StalkerSession, cmd: string, accountToken?: string | null): Promise<string> {
  var headers: { [k: string]: string } = { "Content-Type": "application/json", "X-Stalker-Token": session.token };
  if (accountToken) headers["Authorization"] = "Bearer " + accountToken;
  var res = await fetch(worker("/stalker/link"), { method: "POST", headers: headers, body: JSON.stringify({ cmd: cmd }) });
  if (!res.ok) throw new Error("stalker link " + res.status);
  var json = await res.json();
  return json.url;
}

export async function stalkerEpg(session: StalkerSession, channelId: string, accountToken?: string | null): Promise<any[]> {
  var headers: { [k: string]: string } = { "X-Stalker-Token": session.token };
  if (accountToken) headers["Authorization"] = "Bearer " + accountToken;
  var res = await fetch(worker("/stalker/epg?channel=" + encodeURIComponent(channelId)), { headers: headers });
  if (!res.ok) throw new Error("stalker epg " + res.status);
  var json = await res.json();
  return json.programmes || [];
}

export function proxyStreamUrl(target: string, token: string | null): string {
  var u = worker("/proxy/stream?url=" + encodeURIComponent(target));
  if (token) u += "&token=" + encodeURIComponent(token);
  return u;
}
