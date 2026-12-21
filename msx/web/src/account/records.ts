export interface SourceRecordData {
  type: string;
  name: string;
  url?: string;
  epgUrl?: string;
}

export interface SourceSecret {
  url?: string;
  username?: string;
  password?: string;
  mac?: string;
  serial?: string;
  deviceId?: string;
  deviceId2?: string;
  signature?: string;
}

export interface LocalSource {
  id: string;
  type: string;
  name: string;
  url: string;
  username?: string;
  password?: string;
  mac?: string;
  serial?: string;
  deviceId?: string;
  deviceId2?: string;
  signature?: string;
  epgUrl?: string;
}

export function toRecord(s: LocalSource): { data: SourceRecordData; secret: SourceSecret } | null {
  if (s.type !== "m3u" && s.type !== "xtream" && s.type !== "stalker") return null;
  var data: SourceRecordData = { type: s.type, name: s.name };
  var secret: SourceSecret = {};
  if (s.epgUrl) data.epgUrl = s.epgUrl;
  if (s.type === "m3u") secret.url = s.url;
  if (s.type === "xtream") {
    data.url = s.url;
    if (s.username) secret.username = s.username;
    if (s.password) secret.password = s.password;
  }
  if (s.type === "stalker") {
    data.url = s.url;
    if (s.mac) secret.mac = s.mac.toUpperCase();
    if (s.serial) secret.serial = s.serial;
    if (s.deviceId) secret.deviceId = s.deviceId;
    if (s.deviceId2) secret.deviceId2 = s.deviceId2;
    if (s.signature) secret.signature = s.signature;
    if (s.username) secret.username = s.username;
    if (s.password) secret.password = s.password;
  }
  return { data: data, secret: secret };
}

export function fingerprint(s: LocalSource): string {
  var parts = [s.type, s.name, s.url, s.username || "", s.password || "", s.mac || "", s.serial || "", s.deviceId || "", s.deviceId2 || "", s.signature || "", s.epgUrl || ""];
  var str = parts.join("\u0001");
  var h = 0;
  for (var i = 0; i < str.length; i++) h = ((h << 5) - h + str.charCodeAt(i)) | 0;
  return (h >>> 0).toString(16);
}

export function fromRecord(data: SourceRecordData, secret: SourceSecret | null, base?: LocalSource): LocalSource | null {
  if (data.type !== "m3u" && data.type !== "xtream" && data.type !== "stalker") return null;
  var url = data.type === "m3u" ? (secret && secret.url) : data.url;
  if (!url && base) url = base.url;
  if (!url) return null;
  var out: LocalSource = {
    id: base ? base.id : ("src_" + Date.now()),
    type: data.type,
    name: data.name || url,
    url: url,
    epgUrl: data.epgUrl,
    username: secret && secret.username ? secret.username : (base ? base.username : undefined),
    password: secret && secret.password ? secret.password : (base ? base.password : undefined),
    mac: data.type === "stalker" && secret && secret.mac ? secret.mac.toUpperCase() : (base ? base.mac : undefined),
    serial: secret && secret.serial ? secret.serial : (base ? base.serial : undefined),
    deviceId: secret && secret.deviceId ? secret.deviceId : (base ? base.deviceId : undefined),
    deviceId2: secret && secret.deviceId2 ? secret.deviceId2 : (base ? base.deviceId2 : undefined),
    signature: secret && secret.signature ? secret.signature : (base ? base.signature : undefined)
  };
  return out;
}
