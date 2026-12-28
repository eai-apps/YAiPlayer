/** Reads one Xtream catalogue and the guide matching from the local database. */
import { eq } from 'drizzle-orm';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { getDatabase } from '../database/connection';
import * as schema from '../database/schema';
import { epgQueryService } from '../events/epg-query.main';
import { desktopDevice } from './client';
import { Catalogue, Named, ReportPorts, countWithEpgIn, pause } from './source-reports';

/** Category by category, giving the app a turn in between. */
async function readCatalogue(playlistId: string): Promise<Catalogue> {
    const db = await getDatabase();
    const found: Catalogue = { channels: [], movies: [], series: [], channelKeys: [] };
    const categories = await db
        .select({ id: schema.categories.id, type: schema.categories.type })
        .from(schema.categories)
        .where(eq(schema.categories.playlistId, playlistId));
    let sinceYield = 0;
    for (const category of categories) {
        const rows = await db
            .select({
                title: schema.content.title,
                added: schema.content.added,
                epg: schema.content.epgChannelId,
            })
            .from(schema.content)
            .where(eq(schema.content.categoryId, category.id));
        for (const row of rows) {
            const added = Number(row.added);
            const item: Named = added > 0 ? [row.title, added * 1000] : row.title;
            if (category.type === 'live') {
                found.channels.push(item);
                found.channelKeys.push(row.epg?.trim() || row.title);
            } else {
                found[category.type].push(item);
            }
        }
        sinceYield += rows.length;
        if (sinceYield >= 2_000) {
            sinceYield = 0;
            await pause();
        }
    }
    return found;
}

export function databaseReportPorts(userData: string): ReportPorts {
    const dir = join(userData, 'yai-source-news');
    const file = (recordId: string) =>
        join(dir, `${recordId.replace(/[^A-Za-z0-9_-]/g, '_')}.json`);
    return {
        device: desktopDevice().name,
        catalogue: readCatalogue,
        countWithEpg: countWithEpgIn(async (keys, sourceUrls) => {
            const found = await epgQueryService.resolveChannelMetadata(keys, { sourceUrls });
            return new Set(keys.filter((key) => found[key]));
        }),
        async readSeen(recordId) {
            try {
                return JSON.parse(await readFile(file(recordId), 'utf8'));
            } catch {
                return null;
            }
        },
        async writeSeen(recordId, seen) {
            await mkdir(dir, { recursive: true });
            await writeFile(file(recordId), JSON.stringify(seen), 'utf8');
        },
    };
}
