// Copyright (C) 2026 YAi. All rights reserved.
import Foundation
import Security
import CryptoKit

enum RemoteError: Error { case identity, protocolError, code, connection }

/// A client identity generated locally and shared only with the selected TV.
enum RemoteIdentity {
    private static let tag = Data("com.yai.iptv.player.ios.remote.v2".utf8)
    private static let label = "YAiPlayer Remote v2"

    static func load() throws -> SecIdentity {
        if let found = existing() { return found }
        let query: [CFString: Any] = [kSecClass: kSecClassKey, kSecAttrApplicationTag: tag,
                                      kSecAttrKeyType: kSecAttrKeyTypeRSA, kSecReturnRef: true]
        var raw: CFTypeRef?
        let key: SecKey
        if SecItemCopyMatching(query as CFDictionary, &raw) == errSecSuccess, let raw {
            key = raw as! SecKey
        } else {
            let attrs: [CFString: Any] = [
                kSecAttrKeyType: kSecAttrKeyTypeRSA, kSecAttrKeySizeInBits: 2048,
                kSecPrivateKeyAttrs: [kSecAttrApplicationTag: tag, kSecAttrIsPermanent: true,
                                      kSecAttrAccessible: kSecAttrAccessibleWhenUnlockedThisDeviceOnly] as [CFString: Any]
            ]
            guard let created = SecKeyCreateRandomKey(attrs as CFDictionary, nil) else { throw RemoteError.identity }
            key = created
        }
        guard let pub = SecKeyCopyPublicKey(key),
              let encoded = SecKeyCopyExternalRepresentation(pub, nil) as Data? else { throw RemoteError.identity }
        let signOID = Data([6,9,42,134,72,134,247,13,1,1,11,5,0])
        let rsaOID = Data([6,9,42,134,72,134,247,13,1,1,1,5,0])
        let signature = der(48, signOID)
        let subject = der(48, der(49, der(48, Data([6,3,85,4,3]) + der(12, Data(label.utf8)))))
        let fmt = DateFormatter()
        fmt.locale = Locale(identifier: "en_US_POSIX")
        fmt.timeZone = TimeZone(secondsFromGMT: 0)
        fmt.dateFormat = "yyMMddHHmmss'Z'"
        let dates = [-86400.0, 315360000.0].map { der(23, Data(fmt.string(from: Date(timeIntervalSinceNow: $0)).utf8)) }
        let info = der(48, der(48, rsaOID) + der(3, Data([0]) + encoded))
        var body = Data([2,1,1])
        for item in [signature, subject, der(48, dates[0] + dates[1]), subject, info] { body.append(item) }
        let tbs = der(48, body)
        guard let signed = SecKeyCreateSignature(key, .rsaSignatureMessagePKCS1v15SHA256, tbs as CFData, nil) as Data? else { throw RemoteError.identity }
        let certificate = der(48, tbs + signature + der(3, Data([0]) + signed))
        guard let cert = SecCertificateCreateWithData(nil, certificate as CFData) else { throw RemoteError.identity }
        let insert: [CFString: Any] = [kSecClass: kSecClassCertificate, kSecValueRef: cert, kSecAttrLabel: label]
        guard SecItemAdd(insert as CFDictionary, nil) == errSecSuccess, let result = existing() else { throw RemoteError.identity }
        return result
    }

    private static func existing() -> SecIdentity? {
        let q: [CFString: Any] = [kSecClass: kSecClassIdentity, kSecAttrLabel: label, kSecReturnRef: true]
        var raw: CFTypeRef?
        guard SecItemCopyMatching(q as CFDictionary, &raw) == errSecSuccess, let raw else { return nil }
        return (raw as! SecIdentity)
    }

    private static func der(_ type: UInt8, _ content: Data) -> Data {
        let n = content.count
        let size: [UInt8] = n < 128 ? [UInt8(n)] : n < 256 ? [129,UInt8(n)] : [130,UInt8(n >> 8),UInt8(n & 255)]
        return Data([type] + size) + content
    }

    static func proof(_ id: SecIdentity, peer: SecCertificate, code: String) throws -> Data {
        let digits = Array(code.utf8)
        guard digits.count == 6 else { throw RemoteError.code }
        let bytes = stride(from: 0, to: 6, by: 2).compactMap { UInt8(String(decoding: digits[$0...($0+1)], as: UTF8.self), radix: 16) }
        guard bytes.count == 3 else { throw RemoteError.code }
        var own: SecCertificate?
        guard SecIdentityCopyCertificate(id, &own) == errSecSuccess, let own else { throw RemoteError.identity }
        var data = Data()
        for cert in [own, peer] {
            guard let pub = SecCertificateCopyKey(cert), let encoded = SecKeyCopyExternalRepresentation(pub, nil) as Data? else { throw RemoteError.identity }
            var input = ArraySlice<UInt8>(encoded)
            func read(_ kind: UInt8) throws -> ArraySlice<UInt8> {
                guard input.popFirst() == kind, let first = input.popFirst() else { throw RemoteError.identity }
                var count = Int(first)
                if count >= 128 {
                    let width = count - 128
                    guard (1...3).contains(width), input.count >= width else { throw RemoteError.identity }
                    count = input.prefix(width).reduce(0) { $0 * 256 + Int($1) }
                    input = input.dropFirst(width)
                }
                guard count <= input.count else { throw RemoteError.identity }
                defer { input = input.dropFirst(count) }
                return input.prefix(count)
            }
            let sequence = try read(48)
            input = sequence
            for _ in 0..<2 { data.append(contentsOf: try read(2).drop(while: { $0 == 0 })) }
        }
        data.append(contentsOf: bytes.dropFirst())
        let result = Data(SHA256.hash(data: data))
        guard result.first == bytes.first else { throw RemoteError.code }
        return result
    }
}
