// Copyright (C) 2026 YAi. All rights reserved.
import CryptoKit
import Foundation

/// Сервер аккаунта и запасные дороги к нему. Там, где Cloudflare закрыт, запрос идёт через наш ретранслятор:
/// сработавшая дорога держится полчаса, потом снова пробуем напрямую.
actor YaiRoutes {
    static let shared = YaiRoutes()
    static let api = "https://yaiplayer-api.yai-media-player.workers.dev"
    static let site = "https://yaiplayer.pages.dev"

    private struct Relay { let number: Int; let base: String; let certificate: String }

    /// У ретранслятора нет имени: приложение верит только его сертификату.
    private let relays = [
        Relay(number: 1, base: "https://194.26.203.2:8443", certificate: "1311c85f3584b8627cf6434355338982486a5cf59cee06c8ebe0a5d243fdefe9"),
        Relay(number: 2, base: "https://130.49.185.16:8443", certificate: "771205b3c5f3f4ac42964970916926e5c20cff0c5d3fd2c44922351205213e40"),
        Relay(number: 3, base: "https://143.246.223.135:9443", certificate: "19c36be67ba4ee96d079c21987cff457668face6db5e803aee7c24376d5fa3b9"),
    ]
    /// Что умеют ретрансляторы, кроме аккаунта.
    private let prefixes = ["yaiplayer-api.yai-media-player.workers.dev": "", "image.tmdb.org": "/tmdb-img"]

    private var working: [String: (Relay, Date)] = [:]
    /// Последняя дорога к серверу аккаунта: 0 — напрямую, N — «сервер N».
    private(set) var route: Int?

    private let direct: URLSession = {
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = 15
        config.requestCachePolicy = .reloadIgnoringLocalCacheData
        return URLSession(configuration: config)
    }()

    private lazy var pinned: URLSession = {
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = 15
        config.requestCachePolicy = .reloadIgnoringLocalCacheData
        return URLSession(configuration: config, delegate: Pin(allowed: Set(relays.map(\.certificate))), delegateQueue: nil)
    }()

    func data(_ request: URLRequest) async throws -> (Data, HTTPURLResponse) {
        guard let url = request.url, let host = url.host, let prefix = prefixes[host] else { return try await send(direct, request) }
        let main = host == URL(string: Self.api)?.host
        if let (relay, since) = working[host] {
            if Date().timeIntervalSince(since) < 1800, let answer = try? await send(pinned, through(relay, prefix, request)) {
                if main { route = relay.number }
                return answer
            }
            working[host] = nil
        }
        do {
            let answer = try await send(direct, request)
            if main { route = 0 }
            return answer
        } catch {
            if Task.isCancelled { throw error }
            for relay in relays {
                guard let answer = try? await send(pinned, through(relay, prefix, request)) else { continue }
                working[host] = (relay, Date())
                if main { route = relay.number }
                return answer
            }
            throw error
        }
    }

    private func through(_ relay: Relay, _ prefix: String, _ request: URLRequest) -> URLRequest {
        var copy = request
        guard let url = request.url, let parts = URLComponents(url: url, resolvingAgainstBaseURL: false) else { return copy }
        copy.url = URL(string: relay.base + prefix + parts.percentEncodedPath + (parts.percentEncodedQuery.map { "?" + $0 } ?? ""))
        return copy
    }

    private func send(_ session: URLSession, _ request: URLRequest) async throws -> (Data, HTTPURLResponse) {
        let (data, response) = try await session.data(for: request)
        guard let http = response as? HTTPURLResponse else { throw URLError(.badServerResponse) }
        return (data, http)
    }

    private final class Pin: NSObject, URLSessionDelegate {
        let allowed: Set<String>
        init(allowed: Set<String>) { self.allowed = allowed }

        func urlSession(_ session: URLSession, didReceive challenge: URLAuthenticationChallenge,
                        completionHandler: @escaping (URLSession.AuthChallengeDisposition, URLCredential?) -> Void) {
            guard challenge.protectionSpace.authenticationMethod == NSURLAuthenticationMethodServerTrust,
                  let trust = challenge.protectionSpace.serverTrust,
                  let leaf = (SecTrustCopyCertificateChain(trust) as? [SecCertificate])?.first else { return completionHandler(.cancelAuthenticationChallenge, nil) }
            let print = SHA256.hash(data: SecCertificateCopyData(leaf) as Data).map { String(format: "%02x", $0) }.joined()
            if allowed.contains(print) { completionHandler(.useCredential, URLCredential(trust: trust)) }
            else { completionHandler(.cancelAuthenticationChallenge, nil) }
        }
    }
}

struct AccountError: Error {
    let code: String
    var status = 0
}

/// Запросы к серверу аккаунта. Ошибка — коротким кодом сервера; «network» — нет связи.
enum AccountAPI {
    static func call(_ method: String, _ path: String, _ body: [String: Any]? = nil, token: String? = nil) async throws -> Any {
        guard let url = URL(string: YaiRoutes.api + path) else { throw AccountError(code: "bad_request") }
        var request = URLRequest(url: url)
        request.httpMethod = method
        let build = Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String ?? "1"
        request.setValue("yai/ios/" + build, forHTTPHeaderField: "X-YAi-Client")
        if let token { request.setValue("Bearer " + token, forHTTPHeaderField: "Authorization") }
        if body != nil || !["GET", "DELETE"].contains(method) {
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            request.httpBody = try JSONSerialization.data(withJSONObject: body ?? [:])
        }
        let data: Data, answer: HTTPURLResponse
        do { (data, answer) = try await YaiRoutes.shared.data(request) } catch { throw AccountError(code: "network") }
        let parsed = (try? JSONSerialization.jsonObject(with: data, options: [.fragmentsAllowed])) ?? [String: Any]()
        guard (200..<300).contains(answer.statusCode) else {
            let error = (parsed as? [String: Any])?["error"] as? [String: Any]
            throw AccountError(code: error?["code"] as? String ?? "server_error", status: answer.statusCode)
        }
        return parsed
    }

    static func object(_ method: String, _ path: String, _ body: [String: Any]? = nil, token: String? = nil) async throws -> [String: Any] {
        try await call(method, path, body, token: token) as? [String: Any] ?? [:]
    }

    static func list(_ path: String, token: String?) async throws -> [[String: Any]] {
        try await call("GET", path, token: token) as? [[String: Any]] ?? []
    }
}

/// Ключ данных и вход хранятся в связке ключей и на другие устройства не копируются.
enum Vault {
    private static func query(_ name: String) -> [String: Any] {
        [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: "com.yai.iptv.player.ios.account", kSecAttrAccount as String: name]
    }

    static func read(_ name: String) -> Data? {
        var request = query(name)
        request[kSecReturnData as String] = true
        var result: CFTypeRef?
        return SecItemCopyMatching(request as CFDictionary, &result) == errSecSuccess ? result as? Data : nil
    }

    @discardableResult
    static func write(_ name: String, _ data: Data?) -> Bool {
        SecItemDelete(query(name) as CFDictionary)
        guard let data else { return true }
        var request = query(name)
        request[kSecValueData as String] = data
        request[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        return SecItemAdd(request as CFDictionary, nil) == errSecSuccess
    }
}
