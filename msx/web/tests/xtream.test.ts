import { describe, it, expect } from "vitest";
import { xtreamApi, xtreamLiveUrl, parseXtreamCategories } from "../src/data/xtream";

describe("xtream", () => {
  const auth = { base: "http://xt.example:8080/", username: "a", password: "b" };
  it("builds api and live urls", () => {
    expect(xtreamApi(auth, "get_live_streams")).toContain("player_api.php");
    expect(xtreamLiveUrl(auth, "15", "ts")).toContain("/live/a/b/15.ts");
  });
  it("parses categories", () => {
    const cats = parseXtreamCategories([{ category_id: "1", category_name: "News" }]);
    expect(cats[0].name).toBe("News");
  });
});
