import assert from 'node:assert/strict';
import test from 'node:test';
import { identityFor, isCanonicalMac, randomMac, reliableMac } from './stalker.mjs';

const bytes = (...values) => {
    let i = 0;
    return () => values[i++] / 256;
};

test('reliable MAC uses the YAI prefix and the supplied bytes', () => {
    assert.equal(reliableMac(bytes(0x0a, 0x0b, 0x0c)), '59:41:49:0A:0B:0C');
    assert.equal(randomMac(bytes(0x11, 0x22, 0x33)), '00:1A:79:11:22:33');
    assert.equal(isCanonicalMac(reliableMac(bytes(1, 2, 3))), true);
});

test('identity matches Android StalkerDeviceDerivation', async () => {
    const id = await identityFor('59:41:49:0A:0B:0C');
    assert.deepEqual(id, {
        serialNumber: '1FCAAE0889535',
        deviceId: '386F7932039C0ED1C40F920F06C426A15808751C5DDDC8D6018732B90E841892',
        deviceId2: '64661FCF277D1BD3C3B4844C6ED8055E37355941485C0975E23B574AAFA34AE0',
    });
    const again = await identityFor('59:41:49:0a:0b:0c');
    assert.deepEqual(again, id);
    const mag = await identityFor('00:1A:79:11:22:33');
    assert.equal(mag.serialNumber, '8F5EA4662E9AD');
    assert.equal(mag.deviceId, 'C0C5AD65A74E359330EB81A353D63CE33C0BA98BE2942F04BB8EB6F97077DA87');
    assert.equal(mag.deviceId2, '7733CE7B24F2D06DBB4FC7909612EA4844F6862BF66841255A12A81208982B91');
    assert.equal(await identityFor('nope'), null);
});
