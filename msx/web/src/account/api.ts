import { config } from "../app/config";
import { apiPath } from "./routes";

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
    "X-YAi-Client": config.tenant + "/tv/1",
    "Content-Type": "application/json"
  };
  if (token) headers["Authorization"] = "Bearer " + token;
  var init: RequestInit = { method: method, headers: headers };
  if (method !== "GET" && method !== "DELETE") init.body = JSON.stringify(body || {});
  var res: Response;
  try {
    res = await fetch(apiPath(config.apiUrl, path), init);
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

export function errorText(code: string): string {
  var map: { [k: string]: string } = {
    network: "Нет сети",
    bad_login: "Неверный логин или пароль",
    unauthorized: "Неверный логин или пароль",
    login_taken: "Логин занят",
    weak_password: "Слабый пароль",
    bad_login_format: "Некорректный логин",
    too_many_attempts: "Слишком много попыток",
    bad_recovery_code: "Неверный код восстановления",
    not_found: "Не найдено",
    account_blocked: "Аккаунт заблокирован",
    device_limit: "Слишком много устройств"
  };
  return map[code] || "Ошибка сервера";
}
