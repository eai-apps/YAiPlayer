package app.yaiplayer.navi.backend;

import static app.yaiplayer.navi.backend.TestMain.assertEquals;

public class NaviStalkerTest {
    public void testReliableMacUsesTheYaiPrefix() {
        assertEquals("mac", "59:41:49:0A:0B:0C", NaviStalker.reliableMac(0x0a, 0x0b, 0x0c));
        assertEquals("mag", "00:1A:79:11:22:33", NaviStalker.randomMac(0x11, 0x22, 0x33));
    }

    public void testIdentityMatchesThePhoneApp() {
        NaviStalker.Identity id = NaviStalker.identityFor("59:41:49:0A:0B:0C");
        assertEquals("serial", "1FCAAE0889535", id.serialNumber);
        assertEquals("device", "386F7932039C0ED1C40F920F06C426A15808751C5DDDC8D6018732B90E841892", id.deviceId);
        assertEquals("device2", "64661FCF277D1BD3C3B4844C6ED8055E37355941485C0975E23B574AAFA34AE0", id.deviceId2);
        NaviStalker.Identity mag = NaviStalker.identityFor("00:1A:79:11:22:33");
        assertEquals("mag serial", "8F5EA4662E9AD", mag.serialNumber);
        assertEquals("mag device", "C0C5AD65A74E359330EB81A353D63CE33C0BA98BE2942F04BB8EB6F97077DA87", mag.deviceId);
        assertEquals("mag device2", "7733CE7B24F2D06DBB4FC7909612EA4844F6862BF66841255A12A81208982B91", mag.deviceId2);
    }
}
