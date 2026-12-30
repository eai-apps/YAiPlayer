// @ts-check
// The picture's size on a stream that is sent in several: which of them
// plays, and the list of them for the selector under the picture.
//
// The best one plays until the viewer picks another. It is not left to an
// engine's own judgement of the connection, which goes by the bit rate the
// playlist claims: a 4K channel that takes 17 megabits a second said 99, and
// no engine ever chose it. What the connection can carry is seen by trying:
// when the picture does not keep up, the next smaller one is taken, for as
// long as the channel is on. A size the viewer picked is kept as it is.
//
// The same rules serve hls.js, the DASH reader (js/playback.js) and the
// apps' own player (js/nativeplayer.js), which each say what there is and
// are told which to play.

/**
 * @typedef {{ id: any, width: number, height: number, fps?: number, bitrate?: number }} Variant
 * @typedef {{ chosen: string|null, steps: number }} Kept what holds over a restart of the same channel
 */

// The first of the picture has this long to come before a smaller one is tried.
const FIRST_MS = 8000;
// Signs of trouble in a row, with nothing going well between them, that take the picture down,
// and how long one counts: two waits hours apart are not a slow connection.
const STRAINS = 2;
const STRAIN_MS = 60000;

/** A picture's size as people say it: 1080p, and 1080p50 where the rate is high. */
export const qualityLabel = (/** @type {Variant} */ v) => `${v.height}p${(v.fps || 0) > 31 ? Math.round(v.fps || 0) : ''}`;

/**
 * The pictures to choose from, the largest first: one of each size and
 * rate, the one with the most bits. One without a size is left out.
 * @param {Variant[]} variants
 * @returns {Variant[]}
 */
export function qualitiesOf(variants) {
  /** @type {Map<string, Variant>} */
  const best = new Map();
  for (const v of variants) {
    if (!(v.height > 0)) continue;
    const had = best.get(qualityLabel(v));
    if (!had || (v.bitrate || 0) > (had.bitrate || 0)) best.set(qualityLabel(v), v);
  }
  return [...best.values()].sort((a, b) => b.width * b.height - a.width * a.height || (b.fps || 0) - (a.fps || 0));
}

export class QualityKeeper {
  /**
   * @param {{ kept: Kept, set: (id: any, now: boolean) => void, show: (list: string[], chosen: string|null, active: string|null) => void }} how
   *        `set` plays a variant, `now` when the one playing is not to be
   *        waited for; `show` tells the selector
   */
  constructor({ kept, set, show }) {
    this.kept = kept;
    this.set = set;
    this.show = show;
    /** @type {Variant[]} */
    this.list = [];
    this.strains = 0;
    this.strainedAt = 0;
    /** @type {ReturnType<typeof setTimeout>|undefined} */
    this.first = undefined;
    this.begun = false;
  }

  /** The one to play: the viewer's, or the best less the steps taken down. */
  get active() {
    const picked = this.kept.chosen && this.list.find((v) => qualityLabel(v) === this.kept.chosen);
    return picked || this.list[Math.min(this.kept.steps, this.list.length - 1)] || null;
  }

  /** What the stream is sent as, when it is known or has changed. */
  offer(/** @type {Variant[]} */ variants) {
    this.list = qualitiesOf(variants);
    if (this.list.length > 1) this.apply(true);
    else this.say();
  }

  say() {
    const { active } = this;
    this.show(this.list.map(qualityLabel), this.kept.chosen, active && qualityLabel(active));
  }

  apply(/** @type {boolean} */ now) {
    this.strains = 0;
    clearTimeout(this.first);
    if (!this.begun) this.first = setTimeout(() => this.stepDown(), FIRST_MS);
    if (this.active) this.set(this.active.id, now);
    this.say();
  }

  /** The viewer's choice; null is the best again, from the top. */
  choose(/** @type {string|null} */ label) {
    this.kept.chosen = label;
    this.kept.steps = 0;
    if (this.list.length > 1) this.apply(false);
  }

  /** A smaller picture, if there is one and the size is not the viewer's own: true when it was taken. */
  stepDown() {
    if (this.list.length < 2 || (this.kept.chosen && this.active && qualityLabel(this.active) === this.kept.chosen)) return false;
    if (this.kept.steps >= this.list.length - 1) return false;
    this.kept.steps++;
    this.apply(true);
    return true;
  }

  /** The picture stopped to wait, or a part of it took longer to come than it lasts. */
  strain(now = Date.now()) {
    if (now - this.strainedAt > STRAIN_MS) this.strains = 0;
    this.strainedAt = now;
    if (++this.strains >= STRAINS) this.stepDown();
  }

  /** A part of the picture came in time. */
  calm() {
    this.begun = true;
    clearTimeout(this.first);
    this.strains = 0;
  }

  /** The first of the picture is here, whatever time it took. */
  started() {
    this.begun = true;
    clearTimeout(this.first);
  }

  stop() { clearTimeout(this.first); }
}
