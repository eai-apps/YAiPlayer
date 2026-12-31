// Copyright (C) 2026 YAi. All rights reserved.
import CommonCrypto
import CryptoKit
import Foundation

/// Шифрование на устройстве. Форматы — yai-cloud/docs/SYNC_API.md, §4, §13, §15: их же пишут Android и сайт.
enum AccountCrypto {
    static let iterations: UInt32 = 310_000
    private static let alphabet = Array("ABCDEFGHJKMNPQRSTUVWXYZ23456789")

    struct Failure: Error {}

    static func b64(_ data: Data) -> String {
        data.base64EncodedString().replacingOccurrences(of: "+", with: "-").replacingOccurrences(of: "/", with: "_").replacingOccurrences(of: "=", with: "")
    }

    static func unb64(_ text: String) throws -> Data {
        var value = text.replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/")
        while value.count % 4 != 0 { value += "=" }
        guard let data = Data(base64Encoded: value) else { throw Failure() }
        return data
    }

    static func random(_ count: Int) -> Data {
        var generator = SystemRandomNumberGenerator()
        return Data((0..<count).map { _ in UInt8.random(in: .min ... .max, using: &generator) })
    }

    static func passwordKey(_ secret: String, salt: Data) throws -> SymmetricKey {
        let password = Array(secret.utf8), saltBytes = [UInt8](salt)
        var out = [UInt8](repeating: 0, count: 32)
        let status = password.withUnsafeBytes { bytes in
            CCKeyDerivationPBKDF(CCPBKDFAlgorithm(kCCPBKDF2), bytes.baseAddress?.assumingMemoryBound(to: Int8.self), password.count,
                                 saltBytes, saltBytes.count, CCPseudoRandomAlgorithm(kCCPRFHmacAlgSHA256), iterations, &out, out.count)
        }
        guard status == kCCSuccess else { throw Failure() }
        return SymmetricKey(data: Data(out))
    }

    static func seal(_ key: SymmetricKey, _ plain: Data) throws -> Data {
        guard let sealed = try AES.GCM.seal(plain, using: key).combined else { throw Failure() }
        return sealed
    }

    static func open(_ key: SymmetricKey, _ sealed: Data) throws -> Data {
        try AES.GCM.open(AES.GCM.SealedBox(combined: sealed), using: key)
    }

    // MARK: Код восстановления

    /// 24 знака без похожих букв и цифр, шесть групп по четыре.
    static func newRecoveryCode() -> String {
        let bytes = [UInt8](random(24))
        let letters = bytes.map { alphabet[Int($0) % alphabet.count] }
        return stride(from: 0, to: 24, by: 4).map { String(letters[$0..<$0 + 4]) }.joined(separator: "-")
    }

    static func normalizeRecovery(_ code: String) -> String {
        code.uppercased().filter { !$0.isWhitespace && $0 != "-" }
    }

    // MARK: Ключ данных

    static func wrapByPassword(_ dataKey: Data, _ password: String) throws -> [String: String] {
        let salt = random(16)
        return ["keySalt": b64(salt), "wrappedByPassword": b64(try seal(passwordKey(password, salt: salt), dataKey))]
    }

    static func newAccountKeys(password: String, recovery: String) throws -> (dataKey: Data, keys: [String: String]) {
        let dataKey = random(32), salt = random(16)
        var keys = try wrapByPassword(dataKey, password)
        keys["wrappedByRecovery"] = b64(salt + (try seal(passwordKey(normalizeRecovery(recovery), salt: salt), dataKey)))
        let pair = P256.KeyAgreement.PrivateKey()
        keys["publicKey"] = b64(pair.publicKey.x963Representation)
        keys["wrappedPrivateKey"] = b64(try seal(SymmetricKey(data: dataKey), pair.derRepresentation))
        return (dataKey, keys)
    }

    static func unlock(password: String, keys: [String: Any]) throws -> Data {
        guard let salt = keys["keySalt"] as? String, let wrapped = keys["wrappedByPassword"] as? String else { throw Failure() }
        return try open(passwordKey(password, salt: unb64(salt)), unb64(wrapped))
    }

    static func unlock(recovery: String, keys: [String: Any]) throws -> Data {
        guard let wrapped = keys["wrappedByRecovery"] as? String else { throw Failure() }
        let blob = try unb64(wrapped)
        guard blob.count > 44 else { throw Failure() }
        return try open(passwordKey(normalizeRecovery(recovery), salt: Data(blob.prefix(16))), Data(blob.dropFirst(16)))
    }

    // MARK: Секреты источников

    static func encrypt(_ dataKey: Data, _ object: [String: Any]) throws -> String {
        b64(try seal(SymmetricKey(data: dataKey), JSONSerialization.data(withJSONObject: object)))
    }

    static func decrypt(_ dataKey: Data, _ secret: String) throws -> [String: Any] {
        guard let object = try JSONSerialization.jsonObject(with: open(SymmetricKey(data: dataKey), unb64(secret))) as? [String: Any] else { throw Failure() }
        return object
    }

    // MARK: Передача ключа

    private static func shared(_ key: P256.KeyAgreement.PrivateKey, _ other: P256.KeyAgreement.PublicKey, _ info: String) throws -> SymmetricKey {
        try key.sharedSecretFromKeyAgreement(with: other)
            .hkdfDerivedSymmetricKey(using: SHA256.self, salt: Data(), sharedInfo: Data(info.utf8), outputByteCount: 32)
    }

    static func wrapForDevice(_ dataKey: Data, publicKey: String) throws -> String {
        let device = try P256.KeyAgreement.PublicKey(x963Representation: unb64(publicKey))
        let once = P256.KeyAgreement.PrivateKey()
        return b64(once.publicKey.x963Representation + (try seal(shared(once, device, "yai-key-transfer-v1"), dataKey)))
    }

    static func unwrapOnDevice(_ key: P256.KeyAgreement.PrivateKey, _ wrapped: String) throws -> Data {
        try openEnvelope(key, wrapped, "yai-key-transfer-v1")
    }

    /// Плейлист, добавленный в боте: запечатан открытым ключом аккаунта.
    static func openInbox(_ dataKey: Data, wrappedPrivateKey: String, sealed: String) throws -> [String: Any] {
        let key = try P256.KeyAgreement.PrivateKey(derRepresentation: open(SymmetricKey(data: dataKey), unb64(wrappedPrivateKey)))
        guard let object = try JSONSerialization.jsonObject(with: openEnvelope(key, sealed, "yai-inbox-v1")) as? [String: Any] else { throw Failure() }
        return object
    }

    private static func openEnvelope(_ key: P256.KeyAgreement.PrivateKey, _ text: String, _ info: String) throws -> Data {
        let blob = try unb64(text)
        guard blob.count > 65 + 28 else { throw Failure() }
        let other = try P256.KeyAgreement.PublicKey(x963Representation: Data(blob.prefix(65)))
        return try open(shared(key, other, info), Data(blob.dropFirst(65)))
    }

    /// Имя записи: начало и первые 16 байт SHA-256 от «профиль|источник».
    static func recordID(_ prefix: String, profile: String, source: String) -> String {
        prefix + SHA256.hash(data: Data((profile + "|" + source).utf8)).prefix(16).map { String(format: "%02x", $0) }.joined()
    }
}
