export var RELAYS = [
  { number: 1, id: "operator", base: "https://194.26.203.2:8443" },
  { number: 2, id: "dutch", base: "https://130.49.185.16:8443" },
  { number: 3, id: "moldova", base: "https://143.246.223.135:9443" }
];

export function apiPath(base: string, path: string): string {
  return base.replace(/\/+$/, "") + path;
}
