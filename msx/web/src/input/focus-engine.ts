export interface FocusRect {
  id: string;
  left: number;
  top: number;
  right: number;
  bottom: number;
  el: HTMLElement;
}

export type Dir = "up" | "down" | "left" | "right";

function center(r: FocusRect): { x: number; y: number } {
  return { x: (r.left + r.right) / 2, y: (r.top + r.bottom) / 2 };
}

export function collectFocusable(root: ParentNode): FocusRect[] {
  var nodes = root.querySelectorAll("[data-fid]");
  var out: FocusRect[] = [];
  for (var i = 0; i < nodes.length; i++) {
    var el = nodes[i] as HTMLElement;
    if (el.getAttribute("data-disabled") === "1") continue;
    var b = el.getBoundingClientRect();
    if (b.width < 2 || b.height < 2) continue;
    var id = el.getAttribute("data-fid") || ("f" + i);
    el.setAttribute("data-fid", id);
    out.push({ id: id, left: b.left, top: b.top, right: b.right, bottom: b.bottom, el: el });
  }
  return out;
}

export function pickNext(items: FocusRect[], currentId: string | null, dir: Dir): FocusRect | null {
  if (!items.length) return null;
  var cur: FocusRect | null = null;
  for (var i = 0; i < items.length; i++) if (items[i].id === currentId) cur = items[i];
  if (!cur) return items[0];
  var cc = center(cur);
  var best: FocusRect | null = null;
  var bestScore = 1e12;
  for (var j = 0; j < items.length; j++) {
    var it = items[j];
    if (it.id === cur.id) continue;
    var c = center(it);
    var dx = c.x - cc.x;
    var dy = c.y - cc.y;
    var ok = false;
    if (dir === "left" && dx < -4) ok = true;
    if (dir === "right" && dx > 4) ok = true;
    if (dir === "up" && dy < -4) ok = true;
    if (dir === "down" && dy > 4) ok = true;
    if (!ok) continue;
    var primary = (dir === "left" || dir === "right") ? Math.abs(dx) : Math.abs(dy);
    var secondary = (dir === "left" || dir === "right") ? Math.abs(dy) : Math.abs(dx);
    var score = primary + secondary * 2.2;
    if (score < bestScore) {
      bestScore = score;
      best = it;
    }
  }
  return best;
}

export class FocusEngine {
  currentId: string | null = null;
  memory: { [screen: string]: string } = {};

  apply(root: ParentNode, preferId?: string | null): void {
    var items = collectFocusable(root);
    var id = preferId || this.currentId;
    var found: FocusRect | null = null;
    for (var i = 0; i < items.length; i++) if (items[i].id === id) found = items[i];
    if (!found && items.length) found = items[0];
    var all = root.querySelectorAll(".is-focused");
    for (var k = 0; k < all.length; k++) all[k].classList.remove("is-focused");
    if (found) {
      found.el.classList.add("is-focused");
      this.currentId = found.id;
      try { found.el.focus(); } catch (e) { /* old TV */ }
      try {
        var parent = found.el.parentNode as HTMLElement;
        if (found.el.scrollIntoView) found.el.scrollIntoView(false);
        if (parent && parent.scrollTop !== undefined) {
          /* keep native */
        }
      } catch (e2) { /* ignore */ }
    } else {
      this.currentId = null;
    }
  }

  move(root: ParentNode, dir: Dir): boolean {
    var items = collectFocusable(root);
    var next = pickNext(items, this.currentId, dir);
    if (!next) return false;
    this.apply(root, next.id);
    return true;
  }

  remember(screen: string): void {
    if (this.currentId) this.memory[screen] = this.currentId;
  }

  restore(screen: string): string | null {
    return this.memory[screen] || null;
  }

  currentEl(root: ParentNode): HTMLElement | null {
    if (!this.currentId) return null;
    var el = root.querySelector('[data-fid="' + this.currentId + '"]');
    return el as HTMLElement;
  }
}
