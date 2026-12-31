// Copyright (C) 2026 YAi. All rights reserved.
import SwiftUI
import Network
import Security
import CryptoKit

private enum Packet {
    static func number(_ n: Int) -> Data {
        var n = max(0, n)
        var data = Data()
        while n > 127 { data.append(UInt8(n & 127) | 128); n >>= 7 }
        data.append(UInt8(n))
        return data
    }
    static func int(_ tag: Int, _ n: Int) -> Data { number(tag * 8) + number(n) }
    static func field(_ tag: Int, _ blob: Data) -> Data { number(tag * 8 + 2) + number(blob.count) + blob }
    static func text(_ tag: Int, _ s: String) -> Data { field(tag, Data(s.utf8)) }

    static func length(_ data: inout Data) -> Int? {
        var n = 0
        for bit in stride(from: 0, to: 35, by: 7) {
            guard let byte = data.popFirst() else { return nil }
            n |= Int(byte & 127) << bit
            if byte < 128 { return n }
        }
        return nil
    }
    static func split(_ payload: Data) throws -> [Int: Data] {
        var data = payload
        var result: [Int: Data] = [:]
        while !data.isEmpty {
            guard let head = length(&data), head > 0 else { throw RemoteError.protocolError }
            switch head & 7 {
            case 0:
                guard let value = length(&data) else { throw RemoteError.protocolError }
                result[head >> 3] = number(value)
            case 2:
                guard let count = length(&data), count <= data.count else { throw RemoteError.protocolError }
                result[head >> 3] = Data(data.prefix(count))
                data = data.dropFirst(count)
            case 1, 5:
                let count = head & 7 == 1 ? 8 : 4
                guard data.count >= count else { throw RemoteError.protocolError }
                data = data.dropFirst(count)
            default: throw RemoteError.protocolError
            }
        }
        return result
    }
    static func scalar(_ data: Data?) -> Int { var d = data ?? Data(); return length(&d) ?? 0 }
}

final class TVRemote: NSObject, ObservableObject, NetServiceBrowserDelegate, NetServiceDelegate {
    enum Phase { case idle, connecting, enterCode, ready, failed }
    @Published var phase = Phase.idle
    @Published var devices: [String: String] = [:]
    @Published var host = ""
    private let discovery = NetServiceBrowser()
    private var services: [NetService] = []
    private var connection: NWConnection?
    private var identity: SecIdentity?
    private var peer: SecCertificate?
    private var buffer = Data()
    private var pairing = false
    private var expected = 0
    private var features = 0
    private var counters = (0, 0)
    private var pinName = ""
    private var attempt = UUID()

    func search() {
        discovery.stop()
        devices.removeAll()
        services.removeAll()
        discovery.delegate = self
        discovery.searchForServices(ofType: "_androidtvremote2._tcp.", inDomain: "local.")
    }

    func netServiceBrowser(_ browser: NetServiceBrowser, didFind service: NetService, moreComing: Bool) {
        services.append(service)
        service.delegate = self
        service.resolve(withTimeout: 8)
    }
    func netServiceDidResolveAddress(_ sender: NetService) {
        if let address = sender.hostName { devices[sender.name] = address }
    }
    func netServiceBrowser(_ browser: NetServiceBrowser, didRemove service: NetService, moreComing: Bool) {
        devices.removeValue(forKey: service.name)
        services.removeAll { $0 == service }
    }
    func stop() { discovery.stop(); disconnect() }
    func disconnect() {
        attempt = UUID()
        connection?.cancel()
        connection = nil
        peer = nil
        buffer.removeAll()
        phase = .idle
    }
    private func fail() { disconnect(); phase = .failed }

    func connect(force: Bool = false) {
        disconnect()
        let address = host.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let octets = address.split(separator: ".").compactMap { UInt8($0) }
        let local = address.split(separator: ".", omittingEmptySubsequences: false).count == 4 && octets.count == 4 && (octets[0] == 10 || (octets[0] == 192 && octets[1] == 168) || (octets[0] == 172 && (16...31).contains(octets[1])))
        guard local || address.hasSuffix(".local.") || address.hasSuffix(".local") else { fail(); return }
        pinName = "tv." + Data(SHA256.hash(data: Data(address.utf8))).base64EncodedString()
        let pin = UserDefaults.standard.data(forKey: pinName)
        pairing = force || pin == nil
        phase = .connecting
        let current = attempt
        DispatchQueue.global(qos: .userInitiated).async {
            let client = try? RemoteIdentity.load()
            DispatchQueue.main.async { [weak self] in
                guard let self, self.attempt == current else { return }
                guard let client else { self.fail(); return }
                self.begin(client, address: address, pin: pin)
            }
        }
        DispatchQueue.main.asyncAfter(deadline: .now() + 18) { [weak self] in
            if let self, self.attempt == current, self.phase == .connecting { self.fail() }
        }
    }

    private func begin(_ client: SecIdentity, address: String, pin: Data?) {
        identity = client
        guard let local = sec_identity_create(client) else { fail(); return }
        let tls = NWProtocolTLS.Options()
        let options = tls.securityProtocolOptions
        sec_protocol_options_set_local_identity(options, local)
        sec_protocol_options_set_min_tls_protocol_version(options, .TLSv12)
        let current = attempt
        sec_protocol_options_set_verify_block(options, { [weak self] _, trust, complete in
            let object = sec_trust_copy_ref(trust).takeRetainedValue()
            guard let self, self.attempt == current,
                  let chain = SecTrustCopyCertificateChain(object) as? [SecCertificate],
                  let certificate = chain.first else { complete(false); return }
            let digest = Data(SHA256.hash(data: SecCertificateCopyData(certificate) as Data))
            guard self.pairing || digest == pin else { complete(false); return }
            self.peer = certificate
            complete(true)
        }, .main)
        let config = NWParameters(tls: tls, tcp: NWProtocolTCP.Options())
        config.prohibitedInterfaceTypes = [.cellular]
        let socket = NWConnection(host: NWEndpoint.Host(address), port: pairing ? 6467 : 6466, using: config)
        connection = socket
        socket.stateUpdateHandler = { [weak self] state in
            guard let self, self.attempt == current else { return }
            switch state {
            case .ready:
                if self.pairing {
                    self.expected = 11
                    self.send(10, Packet.text(1,"atvremote") + Packet.text(2,"YAiPlayer"))
                }
                self.receive()
            case .failed, .cancelled: self.fail()
            default: break
            }
        }
        socket.start(queue: .main)
    }

    private func receive() {
        let current = attempt
        connection?.receive(minimumIncompleteLength: 1, maximumLength: 65536) { [weak self] data, _, ended, error in
            guard let self, self.attempt == current else { return }
            if let data { self.buffer.append(data) }
            do {
                while !self.buffer.isEmpty {
                    var bytes = self.buffer
                    guard let n = Packet.length(&bytes) else {
                        if self.buffer.count >= 5 { throw RemoteError.protocolError }
                        break
                    }
                    guard n <= 1048576 else { throw RemoteError.protocolError }
                    guard bytes.count >= n else { break }
                    self.buffer = bytes.dropFirst(n)
                    try self.handle(Packet.split(Data(bytes.prefix(n))))
                    if self.attempt != current { return }
                }
            } catch { self.fail(); return }
            if ended || error != nil { self.fail() } else { self.receive() }
        }
    }

    private func handle(_ parts: [Int: Data]) throws {
        if pairing {
            guard Packet.scalar(parts[2]) == 200, parts[expected] != nil else { throw RemoteError.protocolError }
            let encoding = Packet.field(1, Packet.int(1, 3) + Packet.int(2, 6))
            switch expected {
            case 11: expected = 20; send(20, encoding + Packet.int(3, 1))
            case 20: expected = 31; send(30, encoding + Packet.int(2, 1))
            case 31: phase = .enterCode
            case 41:
                guard let peer else { throw RemoteError.identity }
                let digest = Data(SHA256.hash(data: SecCertificateCopyData(peer) as Data))
                UserDefaults.standard.set(digest, forKey: pinName)
                connect()
            default: throw RemoteError.protocolError
            }
            return
        }
        if let config = parts[1] {
            features = Packet.scalar(try Packet.split(config)[1]) & 615
            var device = Packet.int(3,1) + Packet.text(4,"1")
            device += Packet.text(5,"com.yai.iptv.player.ios") + Packet.text(6,"1.0")
            send(1, Packet.int(1,features) + Packet.field(2,device))
        }
        if parts[2] != nil { send(2,Packet.int(1,features)); phase = .ready }
        if let ping = parts[8] { send(9,Packet.int(1,Packet.scalar(try Packet.split(ping)[1]))) }
        if let batch = parts[21] {
            let info = try Packet.split(batch)
            counters = (Packet.scalar(info[1]),Packet.scalar(info[2]))
        }
        if let focus = parts[22], let state = try Packet.split(focus)[2] {
            counters.1 = Packet.scalar(try Packet.split(state)[1])
        }
    }

    private func send(_ field: Int, _ data: Data) {
        var message = pairing ? Packet.int(1,2) + Packet.int(2,200) : Data()
        message.append(Packet.field(field,data))
        let current = attempt
        connection?.send(content: Packet.number(message.count) + message, completion: .contentProcessed { [weak self] error in
            if let self, self.attempt == current, error != nil { self.fail() }
        })
    }

    func confirm(_ code: String) {
        guard phase == .enterCode, let identity, let peer,
              let proof = try? RemoteIdentity.proof(identity, peer: peer, code: code) else { fail(); return }
        expected = 41
        phase = .connecting
        send(40, Packet.field(1,proof))
        let current = attempt
        DispatchQueue.main.asyncAfter(deadline: .now() + 12) { [weak self] in
            if let self, self.attempt == current && self.phase == .connecting { self.fail() }
        }
    }
    func key(_ n: Int) {
        guard phase == .ready else { return }
        send(10,Packet.int(1,n) + Packet.int(2,3))
    }
    /// Открыть приложение на приставке по его ссылке.
    func open(_ link: String) {
        guard phase == .ready else { return }
        send(90, Packet.text(1, link))
    }
    func type(_ text: String) {
        guard phase == .ready, !text.isEmpty else { return }
        let count = text.utf16.count
        let value = Packet.int(1,count) + Packet.int(2,count) + Packet.text(3,text)
        let change = Packet.int(1,1) + Packet.field(2,value)
        send(21, Packet.int(1,counters.0) + Packet.int(2,counters.1) + Packet.field(3,change))
    }
}
