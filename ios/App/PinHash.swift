// Copyright (C) 2026 YAi. All rights reserved.
import CryptoKit
import Foundation
import Security

enum PinHash {
    static func make(_ pin: String) -> String {
        let salt = randomSalt()
        return "sha256:\(salt):\(digest(salt: salt, pin: pin))"
    }

    static func matches(_ pin: String, stored: String?) -> Bool {
        guard let stored, !stored.isEmpty else { return pin.isEmpty }
        let parts = stored.split(separator: ":")
        if parts.count == 3, parts[0] == "sha256" {
            return digest(salt: String(parts[1]), pin: pin) == String(parts[2])
        }
        return stored == pin
    }

    static func randomMac() -> String {
        var bytes = [UInt8](repeating: 0, count: 3)
        _ = SecRandomCopyBytes(kSecRandomDefault, bytes.count, &bytes)
        return String(format: "00:1A:79:%02X:%02X:%02X", bytes[0], bytes[1], bytes[2])
    }

    private static func digest(salt: String, pin: String) -> String {
        SHA256.hash(data: Data((salt + ":" + pin).utf8)).map { String(format: "%02x", $0) }.joined()
    }

    private static func randomSalt() -> String {
        var bytes = [UInt8](repeating: 0, count: 8)
        _ = SecRandomCopyBytes(kSecRandomDefault, bytes.count, &bytes)
        return bytes.map { String(format: "%02x", $0) }.joined()
    }
}

enum LogRedactor {
    static func clean(_ text: String) -> String {
        var out = text
        let patterns = [
            #"https?://\S+"#,
            #"([0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}"#,
            #"(?i)(password|passwd|login|username|token)=([^&\s]+)"#,
        ]
        for pattern in patterns {
            out = out.replacingOccurrences(of: pattern, with: "[скрыто]", options: .regularExpression)
        }
        return out
    }
}
