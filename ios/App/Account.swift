// Copyright (C) 2026 YAi. All rights reserved.
import CryptoKit
import Foundation
import UIKit

/// Аккаунт YAiPlayer на этом устройстве: вход, профили, источники, избранное и история.
/// Порядок обмена и форматы — yai-cloud/docs/SYNC_API.md. Пароли источников шифруются здесь, сервер их не видит.
@MainActor
final class Account: ObservableObject {
    struct Session: Codable { var token: String; var login: String; var id: String }
    struct Device: Identifiable { let id: String; let name: String; let kind: String; let seen: Date; let current: Bool }
    struct KeyRequest: Identifiable { let id: String; let name: String; let key: String }

    @Published private(set) var session: Session?
    @Published private(set) var unlocked = false
    @Published private(set) var syncing = false
    @Published private(set) var lastSync: Date?
    @Published private(set) var lastError: String?
    @Published private(set) var route: Int?
    @Published var requests: [KeyRequest] = []

    weak var store: AppStore?
    private var dataKey: Data? { didSet { unlocked = dataKey != nil } }
    private var records: [String: [String: Any]] = [:]
    private var cursor: Int64 = 0
    private var timer: Task<Void, Never>?
    private var again = false

    /// Источники, удалённые на устройстве: аккаунт узнает о них при следующем обмене.
    private var removed: [String: [String: String]] {
        get { UserDefaults.standard.dictionary(forKey: "accountRemoved") as? [String: [String: String]] ?? [:] }
        set { UserDefaults.standard.set(newValue, forKey: "accountRemoved") }
    }

    init() {
        if let data = Vault.read("session"), let saved = try? JSONDecoder().decode(Session.self, from: data) {
            session = saved
            dataKey = Vault.read("key")
            unlocked = dataKey != nil
        }
    }

    var device: [String: String] { ["name": String(("YAiPlayer iOS · " + UIDevice.current.model).prefix(60)), "kind": "phone"] }

    // MARK: Вход

    private func signedIn(_ answer: [String: Any], key: Data?) throws {
        guard let token = answer["token"] as? String, let account = answer["account"] as? [String: Any], let id = account["id"] as? String else { throw AccountError(code: "server_error") }
        // Прежний аккаунт уходит вместе со своими профилями: чужие плейлисты не смешиваем.
        if let session, session.id != id { store?.dropAccountProfiles() }
        let fresh = Session(token: token, login: account["login"] as? String ?? "", id: id)
        session = fresh
        dataKey = key
        records = [:]
        cursor = 0
        Vault.write("session", try JSONEncoder().encode(fresh))
        Vault.write("key", key)
    }

    /// Возвращает код восстановления: человек записывает его один раз.
    func register(login: String, password: String) async throws -> String {
        let code = AccountCrypto.newRecoveryCode()
        let made = try await Task.detached { try AccountCrypto.newAccountKeys(password: password, recovery: code) }.value
        let name = login.trimmingCharacters(in: .whitespaces)
        let answer = try await AccountAPI.object("POST", "/v1/auth/register", [
            "login": name.lowercased(), "password": password, "recoveryCode": code, "keys": made.keys, "device": device, "profileName": String(name.prefix(40)),
        ])
        try signedIn(answer, key: made.dataKey)
        await sync()
        return code
    }

    func login(_ login: String, _ password: String) async throws {
        let answer = try await AccountAPI.object("POST", "/v1/auth/login", ["login": login.trimmingCharacters(in: .whitespaces).lowercased(), "password": password, "device": device])
        let keys = answer["keys"] as? [String: Any] ?? [:]
        let key = await Self.open(keys) { try AccountCrypto.unlock(password: password, keys: $0) }
        try signedIn(answer, key: key)
        await sync()
    }

    func recover(login: String, code: String, password: String) async throws {
        let answer = try await AccountAPI.object("POST", "/v1/auth/recover", [
            "login": login.trimmingCharacters(in: .whitespaces).lowercased(), "recoveryCode": code, "newPassword": password, "device": device,
        ])
        let keys = answer["keys"] as? [String: Any] ?? [:]
        let key = await Self.open(keys) { try AccountCrypto.unlock(recovery: code, keys: $0) }
        try signedIn(answer, key: key)
        try await rewrap(password)
        await sync()
    }

    private struct Keys: @unchecked Sendable { let value: [String: Any] }

    /// Выведение ключа из пароля занимает доли секунды, поэтому не на главном потоке.
    private static func open(_ keys: [String: Any], _ work: @escaping @Sendable ([String: Any]) throws -> Data) async -> Data? {
        let box = Keys(value: keys)
        return await Task.detached { try? work(box.value) }.value
    }

    /// После восстановления сервер стёр обёртку паролем: ставим новую.
    private func rewrap(_ password: String) async throws {
        guard let dataKey, let session else { return }
        let keys = try await Task.detached { try AccountCrypto.wrapByPassword(dataKey, password) }.value
        _ = try await AccountAPI.call("PUT", "/v1/keys", keys, token: session.token)
    }

    func changePassword(old: String, new: String) async throws {
        guard let session else { return }
        guard let dataKey else { throw AccountError(code: "locked") }
        let keys = try await Task.detached { try AccountCrypto.wrapByPassword(dataKey, new) }.value
        _ = try await AccountAPI.call("POST", "/v1/auth/password", ["oldPassword": old, "newPassword": new, "keys": keys], token: session.token)
    }

    func signOut() async {
        if let session { _ = try? await AccountAPI.call("POST", "/v1/auth/logout", token: session.token) }
        forget()
    }

    func deleteAccount(password: String) async throws {
        guard let session else { return }
        _ = try await AccountAPI.call("DELETE", "/v1/account", ["password": password], token: session.token)
        removed = removed.filter { $0.value["account"] != session.id }
        forget()
    }

    private func forget() {
        timer?.cancel()
        store?.dropAccountProfiles()
        session = nil
        dataKey = nil
        records = [:]
        cursor = 0
        lastSync = nil
        requests = []
        Vault.write("session", nil)
        Vault.write("key", nil)
        for key in UserDefaults.standard.dictionaryRepresentation().keys where key.hasPrefix("agreed.") { UserDefaults.standard.removeObject(forKey: key) }
    }

    // MARK: Пароли источников

    /// Открыть пароли источников паролем аккаунта или кодом восстановления.
    func unlock(_ text: String, recovery: Bool) async throws -> Bool {
        guard let session else { return false }
        let keys = try await AccountAPI.object("GET", "/v1/keys", token: session.token)
        guard let key = await Self.open(keys, { try recovery ? AccountCrypto.unlock(recovery: text, keys: $0) : AccountCrypto.unlock(password: text, keys: $0) }) else { return false }
        keep(key)
        await sync()
        return true
    }

    private func keep(_ key: Data) {
        dataKey = key
        Vault.write("key", key)
        // Прежние записи прошли без паролей: читаем их заново.
        records = [:]
        cursor = 0
        store?.forgetRevisions()
    }

    /// Попросить ключ у другого своего устройства и дождаться «Разрешить».
    func askOtherDevice() async throws -> Bool {
        guard let session else { return false }
        let pair = P256.KeyAgreement.PrivateKey()
        let request = try await AccountAPI.object("POST", "/v1/keys/request", ["devicePub": AccountCrypto.b64(pair.publicKey.x963Representation)], token: session.token)
        guard let id = request["id"] as? String else { return false }
        let until = Date().addingTimeInterval(Double(AccountMerge.number(request["expiresIn"] ?? 600)))
        while Date() < until {
            try await Task.sleep(nanoseconds: 3_000_000_000)
            do {
                let answer = try await AccountAPI.object("GET", "/v1/keys/request/" + id, token: session.token)
                guard answer["status"] as? String == "ok", let wrapped = answer["wrappedForDevice"] as? String else { continue }
                keep(try AccountCrypto.unwrapOnDevice(pair, wrapped))
                await sync()
                return true
            } catch let error as AccountError where error.code == "network" { continue }
            catch let error as AccountError where error.status == 404 { return false }
        }
        return false
    }

    func loadRequests() async {
        guard let session, dataKey != nil, let rows = try? await AccountAPI.list("/v1/keys/requests", token: session.token) else { return }
        requests = rows.compactMap { row in
            guard let id = row["id"] as? String, let key = row["devicePub"] as? String else { return nil }
            return KeyRequest(id: id, name: row["deviceName"] as? String ?? "", key: key)
        }
    }

    func grant(_ request: KeyRequest) async throws {
        guard let session, let dataKey else { return }
        _ = try await AccountAPI.call("POST", "/v1/keys/grant", ["id": request.id, "wrappedForDevice": AccountCrypto.wrapForDevice(dataKey, publicKey: request.key)], token: session.token)
        requests.removeAll { $0.id == request.id }
    }

    /// Впустить приставку по коду с её экрана и передать ей ключ.
    func confirm(code: String) async throws -> String {
        guard let session else { return "" }
        let clean = code.uppercased().filter { $0.isASCII && ($0.isLetter || $0.isNumber) }
        guard clean.count == 6 else { throw AccountError(code: "not_found", status: 404) }
        let info = try await AccountAPI.object("GET", "/v1/pair/" + clean, token: session.token)
        var body: [String: Any] = ["code": info["code"] as? String ?? clean]
        if let key = info["devicePub"] as? String, !key.isEmpty, let dataKey { body["wrappedForDevice"] = try AccountCrypto.wrapForDevice(dataKey, publicKey: key) }
        if let id = store?.currentProfile?.serverID { body["profileId"] = id }
        _ = try await AccountAPI.call("POST", "/v1/pair/confirm", body, token: session.token)
        return info["deviceName"] as? String ?? ""
    }

    // MARK: Telegram

    struct Telegram { let link: URL; let poll: String; let until: Date }
    struct TelegramAnswer { var status: String; var login: String?; var reset: String?; var label: String? }

    func telegram(_ purpose: String) async throws -> Telegram {
        let answer = try await AccountAPI.object("POST", "/v1/auth/telegram/start", ["purpose": purpose, "device": device], token: purpose == "link" ? session?.token : nil)
        guard let text = answer["botUrl"] as? String, let url = URL(string: text), url.host == "t.me", let poll = answer["pollToken"] as? String else { throw AccountError(code: "server_error") }
        return Telegram(link: url, poll: poll, until: Date().addingTimeInterval(Double(AccountMerge.number(answer["expiresIn"] ?? 600))))
    }

    func wait(_ request: Telegram, purpose: String) async throws -> TelegramAnswer {
        while Date() < request.until {
            try await Task.sleep(nanoseconds: 2_500_000_000)
            let answer: [String: Any]
            do { answer = try await AccountAPI.object("POST", "/v1/auth/telegram/poll", ["pollToken": request.poll]) }
            catch let error as AccountError where error.code == "network" { continue }
            let status = answer["status"] as? String ?? "expired"
            if status == "waiting" { continue }
            if status == "ok" && purpose == "login" {
                // Telegram подтверждает человека, но не открывает пароли источников.
                try signedIn(answer, key: nil)
                await sync()
            }
            return TelegramAnswer(status: status, login: answer["login"] as? String, reset: answer["resetToken"] as? String, label: answer["label"] as? String)
        }
        return TelegramAnswer(status: "expired")
    }

    func resetByTelegram(_ answer: TelegramAnswer, password: String, recovery: String) async throws {
        guard let token = answer.reset else { return }
        let mine = session?.login == answer.login ? dataKey : nil
        var body: [String: Any] = ["resetToken": token, "newPassword": password, "device": device]
        if let mine { body["keys"] = try AccountCrypto.wrapByPassword(mine, password) }
        let result = try await AccountAPI.object("POST", "/v1/auth/telegram/reset", body)
        var key = mine
        if key == nil, !recovery.isEmpty { key = await Self.open(result["keys"] as? [String: Any] ?? [:]) { try AccountCrypto.unlock(recovery: recovery, keys: $0) } }
        try signedIn(result, key: key)
        if mine == nil && key != nil { try? await rewrap(password) }
        await sync()
    }

    func telegramLabel() async -> String? {
        guard let session, let rows = try? await AccountAPI.list("/v1/auth/identities", token: session.token) else { return nil }
        return rows.first { $0["type"] as? String == "telegram" }.map { $0["label"] as? String ?? "Telegram" }
    }

    func unlinkTelegram() async throws { _ = try await AccountAPI.call("DELETE", "/v1/auth/identities/telegram", token: session?.token) }

    // MARK: Устройства и профили

    func devices() async throws -> [Device] {
        try await AccountAPI.list("/v1/devices", token: session?.token).compactMap { row in
            guard let id = row["id"] as? String else { return nil }
            return Device(id: id, name: row["name"] as? String ?? "", kind: row["kind"] as? String ?? "", seen: Date(timeIntervalSince1970: Double(AccountMerge.number(row["lastSeen"])) / 1000), current: row["current"] as? Bool ?? false)
        }
    }

    func dropDevice(_ device: Device) async throws { _ = try await AccountAPI.call("DELETE", "/v1/devices/" + device.id, token: session?.token) }

    func createProfile(_ name: String) async throws {
        _ = try await AccountAPI.call("POST", "/v1/profiles", ["name": String(name.trimmingCharacters(in: .whitespaces).prefix(40))], token: session?.token)
        await sync()
    }

    func renameProfile(_ id: String, _ name: String) async throws {
        _ = try await AccountAPI.call("PATCH", "/v1/profiles/" + id, ["name": String(name.trimmingCharacters(in: .whitespaces).prefix(40))], token: session?.token)
        await sync()
    }

    func deleteProfile(_ id: String) async throws {
        _ = try await AccountAPI.call("DELETE", "/v1/profiles/" + id, token: session?.token)
        await sync()
    }

    /// Какие чужие источники показывает подпрофиль (запись `profile_sources`).
    func setPicks(_ profile: Profile, _ picks: [String]) async {
        guard let id = profile.serverID, session != nil else { return }
        store?.setPicks(profile.id, picks)
        do { try await push([change("ps_" + id, id, "profile_sources", ["sources": picks.sorted()])]) } catch { fail(error) }
    }

    // MARK: Обмен

    /// Что-то поменяли на устройстве: обмен через несколько секунд, чтобы правки ушли вместе.
    func changed() {
        guard session != nil else { return }
        timer?.cancel()
        timer = Task { [weak self] in
            try? await Task.sleep(nanoseconds: 4_000_000_000)
            guard !Task.isCancelled else { return }
            await self?.sync()
        }
    }

    /// Удаление помним, пока сервер его не принял: и после выхода из аккаунта, и для плейлиста «для всех».
    func sourceRemoved(_ source: SourceRecord) {
        guard let rev = source.rev else { return }
        let owner = store?.profiles.first(where: { $0.id == source.profileId })?.serverID
        removed[source.id] = ["profile": owner ?? "", "rev": String(rev), "account": session?.id ?? ""]
        changed()
    }

    /// Человек добавил тот же плейлист заново: прежнее удаление отменяется.
    func sourceRestored(_ id: String) {
        guard removed[id] != nil else { return }
        removed[id] = nil
    }

    func sync() async {
        guard let session, let store else { return }
        if syncing { again = true; return }
        syncing = true
        defer {
            syncing = false
            if again { again = false; changed() }
        }
        do {
            let profiles = try await AccountAPI.list("/v1/profiles", token: session.token)
            guard self.session?.token == session.token else { return }
            try await pull(session.token)
            try await takeInbox(session.token)
            store.applyProfiles(profiles)
            applySources()
            applyPicks(profiles)
            try await pushSources()
            applySettings()
            try await syncPersonal()
            try await syncSettings(profiles)
            try await pushStatus()
            lastSync = Date()
            lastError = nil
        } catch { fail(error) }
        route = await YaiRoutes.shared.route
        await loadRequests()
    }

    private func fail(_ error: Error) {
        let code = (error as? AccountError)?.code ?? "server_error"
        lastError = code
        store?.note("account " + code)
        // Устройство отключили или аккаунт закрыт: данные аккаунта с него уходят.
        if (error as? AccountError)?.status == 401 || code == "account_blocked" { forget(); lastError = code }
    }

    private func pull(_ token: String) async throws {
        for _ in 0..<100 {
            let page = try await AccountAPI.object("GET", "/v1/sync?cursor=\(cursor)&limit=500", token: token)
            for record in page["records"] as? [[String: Any]] ?? [] { if let id = record["id"] as? String { records[id] = record } }
            cursor = AccountMerge.number(page["cursor"])
            if page["more"] as? Bool != true { return }
        }
    }

    private func live(_ id: String) -> [String: Any]? { records[id].flatMap { $0["deleted"] as? Bool == true ? nil : $0 } }
    private func rev(_ id: String) -> Int { Int(AccountMerge.number(records[id]?["rev"])) }

    private func change(_ id: String, _ profile: String, _ kind: String, _ data: [String: Any]) -> [String: Any] {
        ["id": id, "profileId": profile, "kind": kind, "baseRev": rev(id), "data": data]
    }

    /// Отправить правки. Принятое запоминается, спорное заменяется записью сервера. Возвращает принятые номера.
    @discardableResult
    private func push(_ changes: [[String: Any]]) async throws -> [String: Int] {
        guard let session else { return [:] }
        var applied = [String: Int]()
        for start in stride(from: 0, to: changes.count, by: 50) {
            let part = Array(changes[start..<min(start + 50, changes.count)])
            let answer = try await AccountAPI.object("POST", "/v1/sync", ["changes": part], token: session.token)
            for row in answer["applied"] as? [[String: Any]] ?? [] {
                guard let id = row["id"] as? String, var record = part.first(where: { $0["id"] as? String == id }) else { continue }
                let rev = Int(AccountMerge.number(row["rev"]))
                record["baseRev"] = nil
                record["rev"] = rev
                record["updatedAt"] = Int64(Date().timeIntervalSince1970 * 1000)
                records[id] = record
                applied[id] = rev
            }
            for row in answer["conflicts"] as? [[String: Any]] ?? [] {
                guard let id = row["id"] as? String else { continue }
                records[id] = row["server"] as? [String: Any]
            }
        }
        return applied
    }

    /// Плейлисты, присланные боту, открывает первое устройство с ключом.
    private func takeInbox(_ token: String) async throws {
        guard let dataKey else { return }
        let waiting = records.values.filter { $0["kind"] as? String == "inbox" && $0["deleted"] as? Bool != true }
        guard !waiting.isEmpty else { return }
        guard let wrapped = try await AccountAPI.object("GET", "/v1/keys", token: token)["wrappedPrivateKey"] as? String else { return }
        var changes = [[String: Any]]()
        for item in waiting {
            guard let id = item["id"] as? String, let profile = item["profileId"] as? String, let sealed = item["secret"] as? String, var data = item["data"] as? [String: Any],
                  let secret = try? AccountCrypto.openInbox(dataKey, wrappedPrivateKey: wrapped, sealed: sealed) else { continue }
            let old = (data["replaces"] as? String).flatMap(live)
            data["replaces"] = nil
            var made = change(old?["id"] as? String ?? id + "-s", old?["profileId"] as? String ?? profile, "source", (old?["data"] as? [String: Any] ?? [:]).merging(data) { $1 })
            if old == nil { made["baseRev"] = 0 }
            made["secret"] = try AccountCrypto.encrypt(dataKey, secret)
            changes.append(made)
            changes.append(["id": id, "profileId": profile, "kind": "inbox", "baseRev": rev(id), "deleted": true])
        }
        if !changes.isEmpty { try await push(changes) }
    }

    private func applySources() {
        guard let store else { return }
        let owners = Dictionary(store.profiles.compactMap { p in p.serverID.map { ($0, p.id) } }, uniquingKeysWith: { a, _ in a })
        for (id, record) in records where record["kind"] as? String == "source" {
            if record["deleted"] as? Bool == true { store.removeFromAccount(id); continue }
            guard removed[id] == nil, let owner = owners[record["profileId"] as? String ?? ""], let data = record["data"] as? [String: Any] else { continue }
            let number = Int(AccountMerge.number(record["rev"]))
            let old = store.sources.first { $0.id == id }
            if let old, old.rev == number { continue }
            // Правка на устройстве новее правки сервера — уйдёт следующей отправкой.
            if let old, old.synced != Self.print(old), (old.editedAt ?? 0) * 1000 > Double(AccountMerge.number(record["updatedAt"])) { store.setRevision(id, number); continue }
            let sealed = record["secret"] as? String ?? ""
            let secret: [String: Any]? = sealed.isEmpty ? [:] : dataKey.flatMap { try? AccountCrypto.decrypt($0, sealed) }
            guard var source = Self.source(id: id, data: data, secret: secret, base: old) else { continue }
            source.profileId = owner
            source.rev = number
            source.synced = Self.print(source)
            store.putFromAccount(source, reload: old != nil && old?.connection != source.connection)
        }
    }

    private func applyPicks(_ profiles: [[String: Any]]) {
        guard let store else { return }
        let main = profiles.first { $0["isMain"] as? Bool == true }?["id"] as? String
        for profile in profiles where profile["isMain"] as? Bool != true {
            guard let id = profile["id"] as? String, let mine = store.profiles.first(where: { $0.serverID == id }) else { continue }
            let picks: [String]
            if let record = live("ps_" + id) { picks = (record["data"] as? [String: Any])?["sources"] as? [String] ?? [] }
            else if profile["shareSources"] as? Bool == true, let owner = store.profiles.first(where: { $0.serverID == main }) { picks = store.sources.filter { $0.profileId == owner.id }.map(\.id) }
            else { picks = [] }
            if (mine.picks ?? []) != picks { store.setPicks(mine.id, picks) }
        }
    }

    private func pushSources() async throws {
        guard let store else { return }
        var changes = [[String: Any]](), prints = [String: String]()
        var left = removed
        for (id, info) in removed {
            if let owner = info["account"], !owner.isEmpty, owner != session?.id { continue }
            // Записи на сервере нет или она уже удалена: помнить больше нечего.
            guard let record = live(id) else { left[id] = nil; continue }
            let profile = record["profileId"] as? String ?? info["profile"] ?? ""
            changes.append(["id": id, "profileId": profile, "kind": "source", "deleted": true, "baseRev": rev(id)])
        }
        for source in store.sources {
            guard let owner = store.profiles.first(where: { $0.id == source.profileId })?.serverID, let (data, secret) = Self.record(source) else { continue }
            let print = Self.print(source)
            guard source.synced != print else { continue }
            // Без ключа пароли не зашифровать: такой источник ждёт, пока их откроют.
            guard let dataKey else { continue }
            var made = change(source.id, owner, "source", data)
            made["secret"] = try AccountCrypto.encrypt(dataKey, secret)
            changes.append(made)
            prints[source.id] = print
        }
        guard !changes.isEmpty else { removed = left; return }
        let applied = try await push(changes)
        for (id, number) in applied {
            if let print = prints[id] { store.markSynced(id, number, print) } else { left[id] = nil }
        }
        // Плейлист успели изменить в другом месте: удаляем ещё раз поверх новой версии.
        let refused = changes.compactMap { change -> [String: Any]? in
            guard change["deleted"] as? Bool == true, let id = change["id"] as? String, applied[id] == nil, live(id) != nil else { return nil }
            var again = change
            again["baseRev"] = rev(id)
            return again
        }
        if !refused.isEmpty { for id in try await push(refused).keys { left[id] = nil } }
        removed = left
        if applied.count < changes.count { applySources() }
    }

    /// Настройки обновления источника, заданные на сайте.
    private func applySettings() {
        guard let store else { return }
        for (id, record) in records where record["kind"] as? String == "source_settings" && record["deleted"] as? Bool != true {
            guard let data = record["data"] as? [String: Any], let source = data["source"] as? String, let mode = data["playlistRefresh"] as? String else { continue }
            let key = "agreed.ss." + id, number = rev(id)
            guard UserDefaults.standard.integer(forKey: key) != number else { continue }
            let every = ["OFF": "off", "STARTUP": "launch", "HOURS_6": "h6", "HOURS_12": "h12"][mode] ?? (mode.hasPrefix("MANUAL:") ? "d" + mode.dropFirst(7) : nil)
            if let every { store.setRefresh(source, every) }
            UserDefaults.standard.set(number, forKey: key)
        }
    }

    // MARK: Избранное и история открытого источника

    private func agreed(_ id: String) -> [String: Int64] {
        (UserDefaults.standard.dictionary(forKey: "agreed." + id) ?? [:]).mapValues { AccountMerge.number($0) }
    }

    private func syncPersonal() async throws {
        guard let store, let profile = store.currentProfile, let server = profile.serverID, let source = store.activeSource, source.rev != nil, store.catalogReady else { return }
        let editID = AccountCrypto.recordID("pe_", profile: server, source: source.id), editKey = "editNew." + profile.id + "|" + source.id
        for _ in 0..<3 where UserDefaults.standard.bool(forKey: editKey) {
            let mine = store.savedEdit(profile.id, source.id)
            var data = live(editID)?["data"] as? [String: Any] ?? [:]
            data["source"] = source.id
            data["hiddenCats"] = mine.hiddenCats.sorted()
            data["hidden"] = mine.hidden.sorted()
            data["catOrder"] = mine.catOrder
            data["order"] = mine.order
            guard try await push([change(editID, server, "playlist_edit", data)])[editID] != nil else { continue }
            // Пока отправляли, могли поменять ещё раз: такая правка уйдёт следующей.
            if store.savedEdit(profile.id, source.id) == mine { UserDefaults.standard.removeObject(forKey: editKey) }
        }
        guard !UserDefaults.standard.bool(forKey: editKey) else { return }
        let edit = live(editID)?["data"] as? [String: Any]
        store.setEdit(edit.map { PlaylistEdit($0) }, profile: profile.id, source: source.id)
        guard !store.channels.isEmpty || !store.movies.isEmpty else { return }

        for (kind, prefix) in [("favorite", "fav_"), ("history", "his_"), ("progress", "pro_")] {
            let id = AccountCrypto.recordID(prefix, profile: server, source: source.id)
            for _ in 0..<3 {
                let known = live(id), data = known?["data"] as? [String: Any] ?? [:]
                let theirs = data["items"] as? [[String: Any]] ?? [], gone = data["gone"] as? [[String: Any]] ?? []
                let placed = known == nil ? [:] : agreed(id), now = Int64(Date().timeIntervalSince1970 * 1000)
                let mine = await store.personal(kind, profile: profile.id, source: source)
                guard store.currentProfile?.id == profile.id, store.activeSourceID == source.id else { return }
                var body: [String: Any] = ["source": source.id]
                let items: [[String: Any]], bring: [[String: Any]], drop: [String], changed: Bool
                if kind == "favorite" {
                    let m = AccountMerge.favorites(server: theirs, local: mine, placed: Set(placed.keys), now: now)
                    (items, bring, drop, changed) = (m.items, m.bring, m.drop, m.changed)
                } else {
                    let m = AccountMerge.watched(server: theirs, gone: gone, local: mine, placed: placed, now: now)
                    (items, bring, drop, changed) = (m.items, m.bring, m.drop, m.changed)
                    body["gone"] = m.gone
                }
                body["items"] = items
                if changed {
                    guard try await push([change(id, server, kind, body)])[id] != nil else { continue }
                }
                guard store.currentProfile?.id == profile.id, store.activeSourceID == source.id else { return }
                let brought = store.applyPersonal(kind, bring: bring, drop: Set(drop), profile: profile.id, source: source)
                let have = Set(mine.map(AccountMerge.key)).union(brought)
                let next = Dictionary(items.filter { have.contains(AccountMerge.key($0)) }.map { (AccountMerge.key($0), NSNumber(value: AccountMerge.at($0))) }, uniquingKeysWith: { a, _ in a })
                UserDefaults.standard.set(next, forKey: "agreed." + id)
                break
            }
        }
    }

    /// Настройки идут в аккаунт, только если это включили: iPad в комнате не должен сам менять вид телефона.
    private func syncSettings(_ profiles: [[String: Any]]) async throws {
        let box = UserDefaults.standard
        guard let store, box.bool(forKey: "syncSettings"), let main = profiles.first(where: { $0["isMain"] as? Bool == true })?["id"] as? String else { return }
        for _ in 0..<3 {
            let known = records.values.first { $0["kind"] as? String == "setting" && $0["deleted"] as? Bool != true && $0["profileId"] as? String == main }
            let id = known?["id"] as? String ?? "set_" + String(main.filter { $0.isLetter || $0.isNumber }.prefix(40))
            let data = known?["data"] as? [String: Any] ?? [:]
            let mine = store.ownSettings()
            let result = SettingsMerge.merge(local: mine, last: box.dictionary(forKey: "settingsLast") as? [String: String], lastAt: (box.dictionary(forKey: "settingsAt") ?? [:]).mapValues(AccountMerge.number),
                                             server: data["values"] as? [String: Any] ?? [:], serverAt: data["at"] as? [String: Any] ?? [:], now: Int64(Date().timeIntervalSince1970 * 1000))
            if result.push { guard try await push([change(id, main, "setting", ["values": result.values, "at": result.at])])[id] != nil else { continue } }
            store.applySettings(result.apply)
            box.set(store.ownSettings(), forKey: "settingsLast")
            box.set(Dictionary(uniqueKeysWithValues: SettingsMerge.keys.compactMap { key in result.at["ios_" + key].map { (key, NSNumber(value: AccountMerge.number($0))) } }), forKey: "settingsAt")
            return
        }
    }

    /// Сведения об источнике для кабинета: когда обновлён, сколько в нём и сколько каналов с программой.
    private func pushStatus() async throws {
        guard let store, let source = store.activeSource, source.rev != nil, let updated = source.updatedAt, store.catalogReady,
              let owner = store.profiles.first(where: { $0.id == source.profileId })?.serverID else { return }
        let id = "st_" + source.id, with = store.channels.filter { store.guideIndex[$0.id] != nil }.count
        var data: [String: Any] = [
            "source": source.id, "device": UIDevice.current.model, "playlistAt": Int64(updated * 1000), "channels": store.channels.count,
            "movies": store.index.films.count, "series": store.index.shows.count, "withEpg": with, "noEpg": store.channels.count - with,
        ]
        if let guide = source.guideUpdatedAt { data["epgAt"] = Int64(guide * 1000) }
        let mark = [data["playlistAt"], data["epgAt"], data["channels"], data["withEpg"]].map { String(AccountMerge.number($0 ?? 0)) }.joined(separator: "|")
        guard UserDefaults.standard.string(forKey: "agreed." + id) != mark else { return }
        data["at"] = Int64(Date().timeIntervalSince1970 * 1000)
        if try await push([change(id, owner, "source_status", data)])[id] != nil { UserDefaults.standard.set(mark, forKey: "agreed." + id) }
    }

    /// Плейлист, загруженный файлом на сайте: лежит в аккаунте зашифрованным.
    func uploadedPlaylist(_ id: String) async throws -> Data {
        guard let session, let dataKey else { throw URLError(.userAuthenticationRequired) }
        let answer = try await AccountAPI.object("GET", "/v1/lists/" + id, token: session.token)
        guard let parts = answer["parts"] as? [String] else { throw URLError(.cannotParseResponse) }
        let packed = try AccountCrypto.open(SymmetricKey(data: dataKey), AccountCrypto.unb64(parts.joined()))
        // gzip без дополнительных полей: заголовок 10 байт, хвост 8.
        guard packed.count > 18, packed[packed.startIndex + 3] == 0 else { throw URLError(.cannotDecodeContentData) }
        let plain = try (Data(packed.dropFirst(10).dropLast(8)) as NSData).decompressed(using: .zlib) as Data
        guard let object = try JSONSerialization.jsonObject(with: plain) as? [String: Any], let text = object["m3u"] as? String else { throw URLError(.cannotParseResponse) }
        return Data(text.utf8)
    }

    // MARK: Запись источника

    static func print(_ s: SourceRecord) -> String {
        [s.kind, s.name, s.url, s.login, s.password, s.mac.uppercased(), s.serial, s.deviceId ?? "", s.deviceId2 ?? "", s.signature ?? "", s.epgUrls.first ?? "", s.profileId].joined(separator: "\u{1}")
    }

    /// Открытая часть и секрет. Файл с этого устройства и демо в аккаунт не идут.
    static func record(_ s: SourceRecord) -> (data: [String: Any], secret: [String: Any])? {
        guard !s.isDemo, !s.url.hasPrefix("/"), !s.url.isEmpty else { return nil }
        var data: [String: Any] = ["type": s.kind, "name": s.name], secret = [String: Any]()
        func put(_ key: String, _ value: String?) { if let value, !value.isEmpty { secret[key] = value } }
        if let guide = s.epgUrls.first(where: { !$0.isEmpty }) { data["epgUrl"] = guide }
        if s.kind == "m3u" { secret["url"] = s.url } else {
            data["url"] = s.url
            put("username", s.login)
            put("password", s.password)
        }
        if s.kind == "stalker" {
            put("mac", s.mac.uppercased())
            put("serial", s.serial)
            put("deviceId", s.deviceId)
            put("deviceId2", s.deviceId2)
            put("signature", s.signature)
        }
        return (data, secret)
    }

    /// Секрет nil — закрыт: остаётся то, что устройство знало раньше.
    static func source(id: String, data: [String: Any], secret: [String: Any]?, base: SourceRecord?) -> SourceRecord? {
        guard let kind = data["type"] as? String, ["m3u", "xtream", "stalker"].contains(kind) else { return nil }
        func text(_ box: [String: Any]?, _ key: String) -> String { (box?[key] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines) }
        let url = kind == "m3u" ? text(secret, "url") : text(data, "url")
        guard !url.isEmpty || base != nil else { return nil }
        var s = base ?? SourceRecord.blank(profile: "")
        s.id = id
        s.kind = kind
        if !url.isEmpty { s.url = url }
        s.name = text(data, "name").isEmpty ? URL(string: s.url)?.host ?? kind : text(data, "name")
        let guide = text(data, "epgUrl")
        if guide.isEmpty { s.epgUrls = Array(s.epgUrls.dropFirst()) } else if s.epgUrls.first != guide { s.epgUrls = [guide] + s.epgUrls.dropFirst() }
        guard let secret else { return s }
        s.login = text(secret, "username")
        s.password = text(secret, "password")
        if kind == "stalker" {
            s.mac = text(secret, "mac").uppercased()
            s.serial = text(secret, "serial")
            s.deviceId = text(secret, "deviceId").isEmpty ? nil : text(secret, "deviceId")
            // Старая запись этих полей не знала: своё не стираем.
            if !text(secret, "deviceId2").isEmpty { s.deviceId2 = text(secret, "deviceId2") }
            if !text(secret, "signature").isEmpty { s.signature = text(secret, "signature") }
        }
        return s
    }
}
