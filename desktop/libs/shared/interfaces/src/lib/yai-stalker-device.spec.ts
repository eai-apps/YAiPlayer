import { identityFor, isCanonicalMac, randomMac, reliableMac } from './yai-stalker-device';

describe('YAiPlayer Stalker device derivation', () => {
    it('builds a MAG MAC and a reliable MAC', () => {
        let index = 0;
        const values = [0x0a / 256, 0x0b / 256, 0x0c / 256];
        const random = () => values[index++ % values.length];

        expect(randomMac(random)).toBe('00:1A:79:0A:0B:0C');
        expect(reliableMac(random)).toBe('59:41:49:0A:0B:0C');
        expect(isCanonicalMac(randomMac())).toBe(true);
        expect(isCanonicalMac(reliableMac())).toBe(true);
        expect(reliableMac().startsWith('59:41:49:')).toBe(true);
        expect(randomMac().startsWith('00:1A:79:')).toBe(true);
    });

    it('derives the same serial and device ids as the Android player', async () => {
        const first = await identityFor('00:1A:79:AB:CD:EF');
        const again = await identityFor('00-1a-79-ab-cd-ef');

        expect(first).toEqual({
            serialNumber: 'FA30BAAEA4EE0',
            deviceId:
                'A446559A63A6A489959198534E649760C6A9A6474DEE7C20314C2F1903B36422',
            deviceId2:
                'F63097EF31EFF0C0D8E20198EB1C3AD80D66A535AC7B247083797DD18EEE9A34',
        });
        expect(again).toEqual(first);
        await expect(identityFor('not-a-mac')).resolves.toBeNull();
        await expect(identityFor('')).resolves.toBeNull();
    });
});
