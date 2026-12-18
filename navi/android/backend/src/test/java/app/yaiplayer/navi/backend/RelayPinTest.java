package app.yaiplayer.navi.backend;

import static app.yaiplayer.navi.backend.TestMain.assertTrue;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

public class RelayPinTest {
    public void testPinIsTheSha256OfTheCertificateBytes() throws Exception {
        byte[] certificate = "leaf-certificate".getBytes(StandardCharsets.UTF_8);
        String pin = hex(MessageDigest.getInstance("SHA-256").digest(certificate));
        assertTrue("match", RelayPin.matches(certificate, pin));
        boolean rejected = false;
        try {
            RelayPin.check(certificate, "00");
        } catch (SecurityException e) {
            rejected = true;
        }
        assertTrue("mismatch rejects before a request would be sent", rejected);
    }

    private static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder();
        for (byte value : bytes) out.append(String.format("%02x", value));
        return out.toString();
    }
}
