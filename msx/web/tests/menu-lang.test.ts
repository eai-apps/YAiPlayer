import { describe, it, expect } from "vitest";
// @ts-ignore a Pages function, plain JavaScript
import { pick, translate } from "../functions/msx/menu.json.js";

describe("the MSX menu follows the television", () => {
  it("chooses and translates", () => {
    expect([pick("de-DE,de;q=0.9"), pick("uk"), pick("fr-FR"), pick("ru"), pick(null)]).toEqual(["de", "uk", "en", "ru", "ru"]);
    expect(JSON.parse(translate('{"title": "Сбросить кэш"}', "de")).title).toBe("Cache leeren");
  });
});
