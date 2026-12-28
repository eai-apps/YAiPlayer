package app.yaiplayer.navi.backend;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** Same MAC and device identity as Android `StalkerDeviceDerivation`. */
public final class NaviStalker {
    private NaviStalker() {}

    public static String reliableMac(int a, int b, int c) {
        return String.format("59:41:49:%02X:%02X:%02X", a & 0xff, b & 0xff, c & 0xff);
    }

    public static String randomMac(int a, int b, int c) {
        return String.format("00:1A:79:%02X:%02X:%02X", a & 0xff, b & 0xff, c & 0xff);
    }

    public static final class Identity {
        public final String serialNumber;
        public final String deviceId;
        public final String deviceId2;

        Identity(String serialNumber, String deviceId, String deviceId2) {
            this.serialNumber = serialNumber;
            this.deviceId = deviceId;
            this.deviceId2 = deviceId2;
        }
    }

    public static Identity identityFor(String canonicalMac) {
        String serial = hex(digest("MD5", canonicalMac)).substring(0, 13);
        return new Identity(serial, hex(digest("SHA-256", canonicalMac)), hex(digest("SHA-256", serial)));
    }

    private static byte[] digest(String algorithm, String text) {
        try {
            return MessageDigest.getInstance(algorithm).digest(text.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) out.append(String.format("%02X", value));
        return out.toString();
    }
}
