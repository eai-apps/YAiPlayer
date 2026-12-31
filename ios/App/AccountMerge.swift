// Copyright (C) 2026 YAi. All rights reserved.
import Foundation

/// Как сходятся списки аккаунта и этого устройства. Без сети и базы, поэтому проверяется отдельно.
/// `placed` — на чём сошлись в прошлый раз: так «здесь удалили» отличается от «здесь этого не находили».
/// Запись, которую устройство не нашло у себя, из аккаунта никогда не выбрасывается.
enum AccountMerge {
    typealias Item = [String: Any]
    static let maxFavorites = 400, maxWatched = 200, maxGone = 100
    private static let keepGone: Int64 = 90 * 24 * 3_600_000

    static func number(_ value: Any?) -> Int64 {
        if let n = value as? NSNumber { return n.int64Value }
        return (value as? String).flatMap(Int64.init) ?? 0
    }

    static func at(_ item: Item) -> Int64 { number(item["at"]) }

    /// Одно и то же на всех устройствах: номер провайдера, а название — только если номера нет.
    static func key(_ item: Item) -> String {
        func text(_ name: String) -> String { (item[name] as? String) ?? (item[name] as? NSNumber)?.stringValue ?? "" }
        let type = text("t")
        if type == "EPISODE" {
            return [type, text("srid").isEmpty ? text("sname") : text("srid"), String(number(item["season"])), String(number(item["ep"]))].joined(separator: "\u{1}")
        }
        return [type, text("rid").isEmpty ? text("name") : text("rid")].joined(separator: "\u{1}")
    }

    struct Favorites { var items: [Item]; var bring: [Item]; var drop: [String]; var changed: Bool }

    static func favorites(server: [Item], local: [Item], placed: Set<String>, now: Int64) -> Favorites {
        let here = Dictionary(local.map { (key($0), $0) }, uniquingKeysWith: { a, _ in a })
        let there = Set(server.map(key))
        let kept = server.filter { here[key($0)] != nil || !placed.contains(key($0)) }
        let drop = here.keys.filter { placed.contains($0) && !there.contains($0) }
        var fresh = [Item]()
        for item in local where !placed.contains(key(item)) && !there.contains(key(item)) && kept.count + fresh.count < maxFavorites {
            var copy = item
            if at(copy) == 0 { copy["at"] = now - Int64(fresh.count) }
            fresh.append(copy)
        }
        return Favorites(items: fresh + kept, bring: kept.filter { here[key($0)] == nil }, drop: drop, changed: !fresh.isEmpty || kept.count != server.count)
    }

    struct Watched { var items: [Item]; var gone: [Item]; var bring: [Item]; var drop: [String]; var changed: Bool }

    private static func newest(_ list: [Item]) -> [String: Item] {
        Dictionary(list.map { (key($0), $0) }, uniquingKeysWith: { at($0) >= at($1) ? $0 : $1 })
    }

    /// История и место остановки: у каждой записи побеждает более позднее время, удалённое ходит списком `gone`.
    static func watched(server: [Item], gone serverGone: [Item], local: [Item], placed: [String: Int64], now: Int64) -> Watched {
        let here = newest(local), there = newest(server)
        var gone = newest(serverGone.filter { now - at($0) < keepGone })
        // Локальный список ограничен: самое старое выпадает само, это не удаление.
        let oldest = local.count >= maxWatched ? local.map(at).min() ?? 0 : 0
        var changed = false
        for (key, time) in placed where here[key] == nil {
            guard var theirs = there[key], at(theirs) <= time, time > oldest else { continue }
            theirs["pos"] = nil
            theirs["dur"] = nil
            theirs["at"] = now
            gone[key] = theirs
            changed = true
        }
        var all = there
        for (key, mine) in here {
            if let theirs = there[key], at(theirs) >= at(mine) { continue }
            if let removed = gone[key], at(removed) >= at(mine) { continue }
            var item = there[key] ?? mine
            for name in ["at", "pos", "dur"] { if let value = mine[name] { item[name] = value } }
            all[key] = item
            changed = true
        }
        let items = all.filter { at(gone[$0.key] ?? ["at": -1]) < at($0.value) }.map(\.value).sorted { at($0) > at($1) }.prefix(maxWatched)
        return Watched(items: Array(items), gone: Array(gone.values.sorted { at($0) > at($1) }.prefix(maxGone)),
                       bring: items.filter { (here[key($0)].map(at) ?? -1) < at($0) },
                       drop: here.filter { at(gone[$0.key] ?? ["at": -1]) >= at($0.value) }.map(\.key), changed: changed)
    }
}

/// Правка плейлиста из кабинета: что скрыто и в каком порядке идти.
/// Настройки между iPhone и iPad: у каждой побеждает более новая. Чужие ключи (Android) проходят нетронутыми.
enum SettingsMerge {
    static let keys = ["appearance", "language", "accent", "shell", "vizoView", "vizoRows", "tiles", "homeRows", "fog", "largerText", "preferredAudio", "preferredSubs",
                       "subSize", "subColor", "subBack", "remindBefore", "guideFuture", "sportLeagues", "systemFont", "channelOrder"]

    /// [last] — что было при прошлой сверке; его нет — на этом устройстве впервые, и верх берёт аккаунт.
    static func merge(local: [String: String], last: [String: String]?, lastAt: [String: Int64], server: [String: Any], serverAt: [String: Any], now: Int64)
        -> (apply: [String: String], values: [String: Any], at: [String: Any], push: Bool) {
        var apply = [String: String](), values = server, at = serverAt, push = false
        for key in keys {
            let name = "ios_" + key, mine = local[key], theirs = server[name] as? String, theirAt = AccountMerge.number(serverAt[name])
            let myAt: Int64 = mine == nil ? -1 : last == nil ? (theirs == nil ? now : -1) : mine != last?[key] ? now : lastAt[key] ?? 0
            if let theirs, theirAt > myAt || theirs == mine { if theirs != mine { apply[key] = theirs } }
            else if let mine { values[name] = mine; at[name] = myAt; push = true }
        }
        return (apply, values, at, push)
    }
}

struct PlaylistEdit: Codable, Equatable, Sendable {
    var hiddenCats = Set<String>()
    var hidden = Set<String>()
    var catOrder = [String]()
    var order = [String: [String]]()

    init() {}

    init(_ data: [String: Any]) {
        hiddenCats = Set(data["hiddenCats"] as? [String] ?? [])
        hidden = Set(data["hidden"] as? [String] ?? [])
        catOrder = data["catOrder"] as? [String] ?? []
        order = data["order"] as? [String: [String]] ?? [:]
    }

    /// Названные идут первыми в своём порядке, остальные — как у провайдера.
    static func sorted<T>(_ list: [T], _ order: [String], _ key: (T) -> String) -> [T] {
        guard !order.isEmpty else { return list }
        let place = Dictionary(order.enumerated().map { ($1, $0) }, uniquingKeysWith: { a, _ in a })
        return list.enumerated().sorted { a, b in
            let x = place[key(a.element)] ?? Int.max, y = place[key(b.element)] ?? Int.max
            return x == y ? a.offset < b.offset : x < y
        }.map(\.element)
    }
}
