/**
 * A provider shifts its schedule and the old row can stay next to the new one
 * (another guide source, or a listing that was never replaced), so a channel
 * shows two programmes "on air". Of two rows that really overlap only the
 * fresher one is kept: the one from the more recently imported source, then
 * the one stored later.
 */
export interface OverlapRow {
    id: number;
    start: string;
    stop: string | null;
    sourceUrl: string | null;
}

/** Neighbouring listings often overlap by a few minutes; that is not stale. */
const TOLERATED_MS = 10 * 60 * 1000;
const TOLERATED_SHARE = 0.25;

function conflicts(a: [number, number], b: [number, number]): boolean {
    const shared = Math.min(a[1], b[1]) - Math.max(a[0], b[0]);
    const shortest = Math.min(a[1] - a[0], b[1] - b[0]);
    return shared > Math.min(TOLERATED_MS, shortest * TOLERATED_SHARE);
}

export function dropStaleOverlaps<T extends OverlapRow>(
    rows: T[],
    sourceUpdatedAt: ReadonlyMap<string, string> = new Map()
): T[] {
    const freshness = (row: T) =>
        sourceUpdatedAt.get(row.sourceUrl ?? '') ?? '';
    const ranked = [...rows].sort(
        (a, b) => freshness(b).localeCompare(freshness(a)) || b.id - a.id
    );
    const taken: Array<[number, number]> = [];
    const kept = new Set<T>();
    for (const row of ranked) {
        const span: [number, number] = [
            Date.parse(row.start),
            Date.parse(row.stop ?? ''),
        ];
        if (!(span[1] > span[0])) {
            kept.add(row);
            continue;
        }
        if (taken.some((other) => conflicts(span, other))) continue;
        taken.push(span);
        kept.add(row);
    }
    return rows.filter((row) => kept.has(row));
}
