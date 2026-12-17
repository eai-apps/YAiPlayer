import { favoriteItemKey, favoriteRecordId, sourceFromRecord, sourceRecord } from './records';

describe('source and favorite records', () => {
    it('puts the m3u address in the secret and the stalker address in the open data', () => {
        const m3u = sourceRecord({
            localId: 'a',
            type: 'm3u',
            name: 'List',
            url: 'https://example.test/get.php?token=1',
            epgUrl: 'https://example.test/epg.xml',
            updatedAt: 1,
        });
        expect(m3u.data).toEqual({
            type: 'm3u',
            name: 'List',
            epgUrl: 'https://example.test/epg.xml',
        });
        expect(m3u.secret).toEqual({ url: 'https://example.test/get.php?token=1' });

        const stalker = sourceRecord({
            localId: 'b',
            type: 'stalker',
            name: 'Portal',
            url: 'http://portal.example/c/',
            mac: '00:1a:79:11:22:33',
            serial: 'SN1',
            deviceId: 'D1',
            deviceId2: 'D2',
            signature: 'SIG',
            username: 'user',
            password: 'secret',
            updatedAt: 2,
        });
        expect(stalker.data).toEqual({
            type: 'stalker',
            name: 'Portal',
            url: 'http://portal.example/c/',
        });
        expect(stalker.secret).toEqual({
            mac: '00:1A:79:11:22:33',
            serial: 'SN1',
            deviceId: 'D1',
            deviceId2: 'D2',
            signature: 'SIG',
            username: 'user',
            password: 'secret',
        });
        const back = sourceFromRecord(stalker.data, stalker.secret!, 'b', 2);
        expect(back?.password).toBe('secret');
        expect(back?.mac).toBe('00:1A:79:11:22:33');
    });

    it('builds a stable favorite id and the Android item key', () => {
        expect(favoriteRecordId('profile-1', 'source-1')).toBe(
            favoriteRecordId('profile-1', 'source-1')
        );
        expect(favoriteRecordId('profile-1', 'source-1')).toMatch(/^fav_[0-9a-f]{32}$/);
        const live = favoriteItemKey({ t: 'LIVE', rid: '12', name: 'News', at: 5 });
        expect(live.split('\u0001')).toEqual(['LIVE', '12', 'News', '', '', '', '']);
        const episode = favoriteItemKey({
            t: 'EPISODE',
            srid: '9',
            sname: 'Show',
            rid: '3',
            season: 1,
            ep: 4,
            at: 9,
        });
        expect(episode.split('\u0001')).toEqual(['EPISODE', '3', '', '9', 'Show', '1', '4']);
    });
});
