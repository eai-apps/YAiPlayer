import { L } from "../app/i18n";
import { config } from "../app/config";
import { door } from "../app/door";

export class AccountApiError extends Error {
  status: number;
  code: string;
  constructor(status: number, code: string, message?: string) {
    super(message || code);
    this.status = status;
    this.code = code;
  }
}

export async function apiCall(method: string, path: string, body?: any, token?: string | null): Promise<any> {
  var headers: { [k: string]: string } = {
    "X-YAi-Client": config.client,
    "Content-Type": "application/json"
  };
  if (token) headers["Authorization"] = "Bearer " + token;
  var init: RequestInit = { method: method, headers: headers };
  if (method !== "GET" && method !== "DELETE") init.body = JSON.stringify(body || {});
  var res: Response;
  try {
    res = await door(path, init);
  } catch (e) {
    throw new AccountApiError(0, "network", "network");
  }
  var text = await res.text();
  var parsed: any = null;
  if (text) {
    try { parsed = JSON.parse(text); } catch (e2) { parsed = null; }
  }
  if (!res.ok) {
    var err = parsed && parsed.error ? parsed.error : {};
    throw new AccountApiError(res.status, err.code || "server_error", err.message);
  }
  return parsed;
}

export function errorText(e: any): string {
  var code = e && e.code ? String(e.code) : "";
  if (code === "network") return L("Нет связи с сервером. Проверьте интернет.", "No connection to the server.", "Keine Verbindung zum Server.");
  if (code === "bad_login" || code === "unauthorized") return L("Неверный логин или пароль.", "Wrong login or password.", "Falscher Login oder falsches Passwort.");
  if (code === "too_many_attempts") return L("Слишком много попыток. Подождите немного.", "Too many attempts. Please wait.", "Zu viele Versuche. Bitte warten.");
  if (code === "account_blocked") return L("Аккаунт заблокирован.", "The account is blocked.", "Das Konto ist gesperrt.");
  if (code === "device_limit") return L("Слишком много устройств в аккаунте.", "Too many devices on the account.", "Zu viele Geräte im Konto.");
  return L("Сервер ответил ошибкой. Попробуйте ещё раз.", "The server answered with an error. Try again.", "Serverfehler. Bitte erneut versuchen.");
}
