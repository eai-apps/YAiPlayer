package app.yaiplayer.navi.backend;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * Leaf-certificate pin for an account relay. Callers check this during the TLS
 * handshake, before any request byte (token, password, body) is written.
 */
public final class RelayPin {
    private RelayPin() {}

    public static boolean matches(byte[] encodedCertificate, String expectedSha256Hex) {
        if (encodedCertificate == null || expectedSha256Hex == null) return false;
        return hex(sha256(encodedCertificate)).equals(expectedSha256Hex.toLowerCase());
    }

    public static void check(byte[] encodedCertificate, String expectedSha256Hex) {
        if (!matches(encodedCertificate, expectedSha256Hex)) {
            throw new SecurityException("relay certificate mismatch");
        }
    }

    private static byte[] sha256(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) out.append(String.format("%02x", value));
        return out.toString();
    }
}
