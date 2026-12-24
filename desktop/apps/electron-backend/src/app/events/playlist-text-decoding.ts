/**
 * Playlist bytes → text. Most playlists are UTF-8, but some providers still
 * serve Windows-1251 (Cyrillic): decoded as UTF-8, every channel name became
 * "кракозябры". Valid UTF-8 (with or without BOM) is kept; anything else is
 * read as Windows-1251.
 */
export function decodePlaylistBytes(data: unknown): string {
    if (typeof data === 'string') return repairDoubleEncodedUtf8(data);
    const bytes =
        data instanceof ArrayBuffer
            ? new Uint8Array(data)
            : ArrayBuffer.isView(data)
              ? new Uint8Array(data.buffer, data.byteOffset, data.byteLength)
              : null;
    if (!bytes) return String(data ?? '');
    try {
        return repairDoubleEncodedUtf8(
            new TextDecoder('utf-8', { fatal: true }).decode(bytes)
        );
    } catch {
        try {
            return new TextDecoder('windows-1251').decode(bytes);
        } catch {
            return new TextDecoder('utf-8').decode(bytes);
        }
    }
}

/**
 * UTF-8 text that went through a Latin-1 decode once ("ÐŸÐµÑ€Ð²Ñ‹Ð¹" for
 * "Первый") is turned back, line by line, only where the round trip gives
 * valid UTF-8 with Cyrillic letters in it.
 */
export function repairDoubleEncodedUtf8(text: string): string {
    if (!/[ÐÑ][\u0080-\u00bf\u0152-\u2122]/.test(text)) return text;
    return text
        .split('\n')
        .map((line) => {
            if (!/[ÐÑ][\u0080-\u00bf\u0152-\u2122]/.test(line)) return line;
            const bytes: number[] = [];
            for (const char of line) {
                const code = char.charCodeAt(0);
                const cp1252 = CP1252_REVERSE.get(code);
                if (code <= 0xff) bytes.push(code);
                else if (cp1252 !== undefined) bytes.push(cp1252);
                else return line;
            }
            try {
                const fixed = new TextDecoder('utf-8', { fatal: true }).decode(
                    Uint8Array.from(bytes)
                );
                return /[\u0400-\u04ff]/.test(fixed) ? fixed : line;
            } catch {
                return line;
            }
        })
        .join('\n');
}

/** Windows-1252 characters 0x80–0x9F mapped back to their byte. */
const CP1252_REVERSE = new Map<number, number>([
    [0x20ac, 0x80], [0x201a, 0x82], [0x0192, 0x83], [0x201e, 0x84],
    [0x2026, 0x85], [0x2020, 0x86], [0x2021, 0x87], [0x02c6, 0x88],
    [0x2030, 0x89], [0x0160, 0x8a], [0x2039, 0x8b], [0x0152, 0x8c],
    [0x017d, 0x8e], [0x2018, 0x91], [0x2019, 0x92], [0x201c, 0x93],
    [0x201d, 0x94], [0x2022, 0x95], [0x2013, 0x96], [0x2014, 0x97],
    [0x02dc, 0x98], [0x2122, 0x99], [0x0161, 0x9a], [0x203a, 0x9b],
    [0x0153, 0x9c], [0x017e, 0x9e], [0x0178, 0x9f],
]);
