import {
    decodePlaylistBytes,
    repairDoubleEncodedUtf8,
} from './playlist-text-decoding';

describe('decodePlaylistBytes', () => {
    it('keeps UTF-8', () => {
        const bytes = new TextEncoder().encode('#EXTINF:-1,Первый канал');
        expect(decodePlaylistBytes(bytes)).toBe('#EXTINF:-1,Первый канал');
    });

    it('reads Windows-1251 playlists', () => {
        // "Канал" in Windows-1251
        const bytes = Uint8Array.from([0xca, 0xe0, 0xed, 0xe0, 0xeb]);
        expect(decodePlaylistBytes(bytes)).toBe('Канал');
    });

    it('repairs UTF-8 that was read as Latin-1 once', () => {
        const garbled = Buffer.from('Первый', 'utf8').toString('latin1');
        expect(repairDoubleEncodedUtf8(`#EXTINF:-1,${garbled}`)).toBe(
            '#EXTINF:-1,Первый'
        );
    });

    it('leaves ordinary Latin text alone', () => {
        expect(repairDoubleEncodedUtf8('Ñandú TV')).toBe('Ñandú TV');
    });
});
