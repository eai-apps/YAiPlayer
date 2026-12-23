export interface FocusRect { id: string; left: number; top: number; right: number; bottom: number; el: HTMLElement }
export type Dir = "up" | "down" | "left" | "right";

/**
 * Nearest neighbour in a direction, the way a person expects it: first whatever lies straight ahead,
 * only then something off to the side.
 */
export function pickNext(items: FocusRect[], currentId: string | null, dir: Dir): FocusRect | null {
  var cur: FocusRect | null = null;
  for (var i = 0; i < items.length; i++) if (items[i].id === currentId) cur = items[i];
  if (!cur) return items[0] || null;
  var c = cur;
  var best: FocusRect | null = null, bestScore = Infinity;
  var horiz = dir === "left" || dir === "right";
  items.forEach(function (it) {
    if (it === c) return;
    var gap = dir === "left" ? c.left - it.right : dir === "right" ? it.left - c.right : dir === "up" ? c.top - it.bottom : it.top - c.bottom;
    var tol = Math.min(horiz ? it.right - it.left : it.bottom - it.top, horiz ? c.right - c.left : c.bottom - c.top) / 2;
    if (gap < -tol) return;
    var mid = horiz ? (it.left + it.right) - (c.left + c.right) : (it.top + it.bottom) - (c.top + c.bottom);
    if ((dir === "left" || dir === "up") ? mid >= -2 : mid <= 2) return;
    var over = horiz ? Math.min(c.bottom, it.bottom) - Math.max(c.top, it.top) : Math.min(c.right, it.right) - Math.max(c.left, it.left);
    var side = over > 0 ? 0 : -over;
    var off = horiz ? Math.abs((it.top + it.bottom) - (c.top + c.bottom)) / 2 : Math.abs(it.left - c.left);
    var score = Math.max(0, gap) + side * 3 + (over > 0 ? 0 : 400) + off * 0.15;
    if (score < bestScore) { bestScore = score; best = it; }
  });
  return best;
}
