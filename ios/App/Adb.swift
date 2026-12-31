// Copyright (C) 2026 YAi. All rights reserved.
import Foundation
import Network
import Security

/// Отладка по сети у Android TV (порт 5555). Протокол открытый: команда, два номера, данные.
enum AdbError: Error { case unreachable, refused, secure, broken, remote(String) }

enum AdbWire {
    static let connect: UInt32 = 0x4e58_4e43, auth: UInt32 = 0x4854_5541, open: UInt32 = 0x4e45_504f
    static let okay: UInt32 = 0x5941_4b4f, close: UInt32 = 0x4553_4c43, write: UInt32 = 0x4554_5257, secure: UInt32 = 0x534c_5453

    struct Packet: Equatable { var command: UInt32; var first: UInt32; var second: UInt32; var body: Data }

    static func number(_ value: UInt32) -> Data { withUnsafeBytes(of: value.littleEndian) { Data($0) } }

    static func pack(_ packet: Packet) -> Data {
        let sum = packet.body.reduce(UInt32(0)) { $0 &+ UInt32($1) }
        return [packet.command, packet.first, packet.second, UInt32(packet.body.count), sum, packet.command ^ 0xffff_ffff].reduce(Data()) { $0 + number($1) } + packet.body
    }

    /// Заголовок: команда, номера и длина данных.
    static func head(_ data: Data) -> (packet: Packet, size: Int)? {
        let bytes = [UInt8](data)
        guard bytes.count == 24 else { return nil }
        func at(_ i: Int) -> UInt32 { (0..<4).reduce(UInt32(0)) { $0 | UInt32(bytes[i * 4 + $1]) << UInt32($1 * 8) } }
        guard at(5) == at(0) ^ 0xffff_ffff, at(3) <= 4 << 20 else { return nil }
        return (Packet(command: at(0), first: at(1), second: at(2), body: Data()), Int(at(3)))
    }

    /// Открытый ключ в виде, который ждёт приставка: числа от младшего к старшему и две заготовки для умножения.
    static func publicKey(modulus: [UInt8], exponent: UInt32) -> Data {
        let size = 64
        var bytes = modulus
        while bytes.first == 0 && bytes.count > size * 4 { bytes.removeFirst() }
        let words: [UInt32] = (0..<size).map { i in
            let end = bytes.count - i * 4
            return (0..<4).reduce(UInt32(0)) { $0 << 8 | UInt32(bytes[end - 4 + $1]) }
        }
        var inverse: UInt32 = 1
        for _ in 0..<5 { inverse = inverse &* (2 &- words[0] &* inverse) }
        // 2^4096 по модулю ключа: удваиваем единицу.
        var rest = [UInt32](repeating: 0, count: size)
        rest[0] = 1
        for _ in 0..<4096 {
            var carry: UInt32 = 0
            for i in 0..<size { let next = rest[i] >> 31; rest[i] = rest[i] << 1 | carry; carry = next }
            var bigger = carry == 1
            if !bigger {
                bigger = true
                for i in stride(from: size - 1, through: 0, by: -1) where rest[i] != words[i] { bigger = rest[i] > words[i]; break }
            }
            if bigger {
                var borrow: UInt64 = 0
                for i in 0..<size {
                    let take = UInt64(words[i]) + borrow
                    borrow = UInt64(rest[i]) < take ? 1 : 0
                    rest[i] = UInt32(truncatingIfNeeded: UInt64(rest[i]) &+ (1 << 32) &- take)
                }
            }
        }
        var out = number(UInt32(size)) + number(0 &- inverse)
        for word in words { out += number(word) }
        for word in rest { out += number(word) }
        return out + number(exponent)
    }

    /// Число ключа из записи PKCS#1: последовательность из двух целых.
    static func modulus(_ der: Data) -> [UInt8]? {
        let bytes = [UInt8](der)
        var i = 0
        func length() -> Int? {
            guard i < bytes.count else { return nil }
            let first = Int(bytes[i]); i += 1
            if first < 128 { return first }
            let count = first - 128
            guard count <= 4, i + count <= bytes.count else { return nil }
            defer { i += count }
            return bytes[i..<i + count].reduce(0) { $0 << 8 | Int($1) }
        }
        guard bytes.first == 0x30 else { return nil }
        i = 1
        guard length() != nil, i < bytes.count, bytes[i] == 2 else { return nil }
        i += 1
        guard let size = length(), i + size <= bytes.count else { return nil }
        return Array(bytes[i..<i + size])
    }
}

/// Одно подключение к приставке. Команды идут по очереди.
actor Adb {
    private var link: NWConnection?
    private var next: UInt32 = 1
    private var tail: Task<Void, Never>?
    private(set) var ready = false

    private static func key() throws -> SecKey {
        let kind: [String: Any] = [kSecAttrKeyType as String: kSecAttrKeyTypeRSA, kSecAttrKeySizeInBits as String: 2048]
        if let saved = Vault.read("adb"),
           let key = SecKeyCreateWithData(saved as CFData, kind.merging([kSecAttrKeyClass as String: kSecAttrKeyClassPrivate]) { a, _ in a } as CFDictionary, nil) { return key }
        guard let key = SecKeyCreateRandomKey(kind as CFDictionary, nil), let data = SecKeyCopyExternalRepresentation(key, nil) as Data? else { throw AdbError.broken }
        Vault.write("adb", data)
        return key
    }

    /// Первый раз приставка спрашивает «Разрешить отладку?»: ждём ответа до минуты.
    func connect(_ host: String, waiting: @Sendable @escaping () -> Void) async throws {
        close()
        let link = NWConnection(host: NWEndpoint.Host(host), port: 5555, using: .tcp)
        self.link = link
        try await start(link)
        try await send(.init(command: AdbWire.connect, first: 0x0100_0000, second: 256 * 1024, body: Data("host::\0".utf8)))
        let key = try Self.key()
        var signed = false
        while true {
            let packet = try await read(signed ? 60 : 8)
            switch packet.command {
            case AdbWire.connect: ready = true; return
            case AdbWire.secure: throw AdbError.secure
            case AdbWire.auth where packet.first == 1:
                if !signed {
                    signed = true
                    guard let mark = SecKeyCreateSignature(key, .rsaSignatureDigestPKCS1v15SHA1, packet.body as CFData, nil) as Data? else { throw AdbError.broken }
                    try await send(.init(command: AdbWire.auth, first: 2, second: 0, body: mark))
                } else {
                    guard let shared = SecKeyCopyPublicKey(key), let der = SecKeyCopyExternalRepresentation(shared, nil) as Data?, let number = AdbWire.modulus(der) else { throw AdbError.broken }
                    waiting()
                    let text = AdbWire.publicKey(modulus: number, exponent: 65537).base64EncodedString() + " YAiPlayer@iOS\0"
                    try await send(.init(command: AdbWire.auth, first: 3, second: 0, body: Data(text.utf8)))
                }
            default: throw AdbError.broken
            }
        }
    }

    /// Выполнить команду и забрать весь ответ. [service] — «exec:» без терминала, «shell:» обычный.
    func run(_ command: String, service: String = "shell:", limit: Int = 24 << 20) async throws -> Data {
        // Ответы идут одним потоком: следующая команда ждёт, пока закончится прошлая.
        let before = tail
        let job = Task { () throws -> Data in
            _ = await before?.result
            return try await self.perform(command, service, limit)
        }
        tail = Task { _ = await job.result }
        return try await job.value
    }

    private func perform(_ command: String, _ service: String, _ limit: Int) async throws -> Data {
        guard ready else { throw AdbError.unreachable }
        let mine = next
        next += 1
        try await send(.init(command: AdbWire.open, first: mine, second: 0, body: Data((service + command + "\0").utf8)))
        var out = Data()
        while true {
            let packet = try await read(30)
            // Хвост прошлой команды нам не нужен.
            guard packet.second == mine else { continue }
            switch packet.command {
            case AdbWire.okay: continue
            case AdbWire.write:
                out += packet.body
                guard out.count <= limit else { throw AdbError.broken }
                try await send(.init(command: AdbWire.okay, first: mine, second: packet.first, body: Data()))
            case AdbWire.close:
                if packet.first != 0 { try await send(.init(command: AdbWire.close, first: mine, second: packet.first, body: Data())) }
                return out
            default: throw AdbError.broken
            }
        }
    }

    func text(_ command: String) async throws -> String { String(decoding: try await run(command), as: UTF8.self) }

    func close() { link?.cancel(); link = nil; ready = false }

    private func start(_ link: NWConnection) async throws {
        try await withCheckedThrowingContinuation { (done: CheckedContinuation<Void, Error>) in
            let once = Once()
            link.stateUpdateHandler = { state in
                switch state {
                case .ready: if once.first() { done.resume() }
                case .failed, .cancelled: if once.first() { done.resume(throwing: AdbError.unreachable) }
                default: break
                }
            }
            link.start(queue: .global(qos: .userInitiated))
            DispatchQueue.global().asyncAfter(deadline: .now() + 6) { if once.first() { link.cancel(); done.resume(throwing: AdbError.unreachable) } }
        }
    }

    private func send(_ packet: AdbWire.Packet) async throws {
        guard let link else { throw AdbError.unreachable }
        try await withCheckedThrowingContinuation { (done: CheckedContinuation<Void, Error>) in
            link.send(content: AdbWire.pack(packet), completion: .contentProcessed { error in
                if error == nil { done.resume() } else { done.resume(throwing: AdbError.unreachable) }
            })
        }
    }

    private func read(_ seconds: Double) async throws -> AdbWire.Packet {
        guard let (packet, size) = AdbWire.head(try await take(24, seconds)) else { fail(); throw AdbError.broken }
        var full = packet
        if size > 0 { full.body = try await take(size, seconds) }
        return full
    }

    private func take(_ count: Int, _ seconds: Double) async throws -> Data {
        guard let link else { throw AdbError.unreachable }
        do {
            return try await withCheckedThrowingContinuation { (done: CheckedContinuation<Data, Error>) in
                let once = Once()
                link.receive(minimumIncompleteLength: count, maximumLength: count) { data, _, _, _ in
                    guard once.first() else { return }
                    if let data, data.count == count { done.resume(returning: data) } else { done.resume(throwing: AdbError.refused) }
                }
                DispatchQueue.global().asyncAfter(deadline: .now() + seconds) { if once.first() { done.resume(throwing: AdbError.refused) } }
            }
        } catch { fail(); throw error }
    }

    private func fail() { close() }
}

/// Продолжение можно вызвать один раз, а ответ и срок приходят с разных потоков.
private final class Once: @unchecked Sendable {
    private let lock = NSLock()
    private var used = false
    func first() -> Bool { lock.lock(); defer { lock.unlock() }; if used { return false }; used = true; return true }
}

/// Что на приставке выключать нельзя: без этого она не загрузится, потеряет сеть, пульт или магазин.
enum TvApps {
    private static let keep: Set<String> = ["android", "com.android.vending", "com.android.shell", "com.android.settings", "com.android.keychain", "com.android.provision",
                                            "com.android.externalstorage", "com.android.location.fused", "com.android.server.telecom", "com.android.tv", "com.google.android.tvsetup"]
    private static let words = ["systemui", "launcher", "settings", "inputmethod", "keyboard", "ime", "setup", "bluetooth", "wifi", "network", "connectivity", "tethering", "hdmi", "tvinput",
                                "remote", "rcu", "installer", "permission", "webview", "gms", "gsf", "mainline", "providers", "inputdevices", "com.yai."]

    /// [home] отвечают на кнопку «Домой», [keyboard] — выбранная клавиатура.
    static func locked(_ name: String, home: Set<String>, keyboard: String) -> Bool {
        let low = name.lowercased()
        return keep.contains(name) || home.contains(name) || name == keyboard || words.contains { $0 == "ime" ? low.split(separator: ".").contains { $0 == "ime" || $0.hasSuffix("ime") } : low.contains($0) }
    }

    /// Имя пакета идёт в команду приставки, поэтому посторонние знаки не пропускаем.
    static func safe(_ name: String) -> Bool {
        name.range(of: #"^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+$"#, options: .regularExpression) != nil
    }

    static func names(_ text: String) -> [String] {
        text.split(whereSeparator: \.isNewline).map { $0.trimmingCharacters(in: .whitespaces) }.filter { $0.hasPrefix("package:") }.map { String($0.dropFirst(8)) }.filter(safe)
    }

    static func home(_ text: String) -> Set<String> {
        Set(text.split(whereSeparator: \.isNewline).map { $0.trimmingCharacters(in: .whitespaces) }.filter { $0.contains("/") && !$0.contains(" ") }.map { String($0.prefix { $0 != "/" }) })
    }
}
