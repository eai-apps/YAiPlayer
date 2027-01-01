// Copyright (C) 2026 YAi. All rights reserved.
import Foundation
import SQLite3

/// Локальная база. Каждый источник лежит отдельно: обновление одного не переписывает остальные.
/// Запись идёт пачками в своей очереди, поэтому большой плейлист и программа не держат экран.
final class CatalogStore: @unchecked Sendable {
    private var db: OpaquePointer?
    private let queue = DispatchQueue(label: "com.yai.iptv.catalog", qos: .userInitiated)
    private let path: String

    init() {
        let dir = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        path = dir.appendingPathComponent("yai-catalog.sqlite").path
        sqlite3_open(path, &db)
        exec("PRAGMA journal_mode=WAL;")
        exec("PRAGMA synchronous=NORMAL;")
        if version() < 3 {
            // Прежний формат был только в пробных сборках: каталог загрузится заново.
            for table in ["channels", "movies", "programmes", "favorites"] { exec("DROP TABLE IF EXISTS \(table);") }
            exec("PRAGMA user_version=3;")
        }
        exec("""
        CREATE TABLE IF NOT EXISTS channels (
            source TEXT, id TEXT, name TEXT, grp TEXT, url TEXT, logo TEXT, tvg TEXT, catchup INTEGER,
            hidden INTEGER, locked INTEGER, archiveKind TEXT, archiveTemplate TEXT, archiveDays INTEGER,
            headers TEXT, shift INTEGER, number INTEGER, rid TEXT, cat TEXT, PRIMARY KEY (source, id)
        );
        """)
        exec("""
        CREATE TABLE IF NOT EXISTS movies (
            source TEXT, id TEXT, name TEXT, grp TEXT, url TEXT, poster TEXT, plot TEXT, series INTEGER,
            headers TEXT, rid TEXT, PRIMARY KEY (source, id)
        );
        """)
        exec("""
        CREATE TABLE IF NOT EXISTS programmes (
            source TEXT, channel TEXT, start INTEGER, stop INTEGER, title TEXT, detail TEXT, event TEXT,
            PRIMARY KEY (source, channel, start)
        ) WITHOUT ROWID;
        """)
        exec("CREATE TABLE IF NOT EXISTS favorites (profile TEXT, id TEXT, at INTEGER, PRIMARY KEY (profile, id)) WITHOUT ROWID;")
        exec("CREATE TABLE IF NOT EXISTS watched (profile TEXT, id TEXT, PRIMARY KEY (profile, id)) WITHOUT ROWID;")
        // История и место остановки в том виде, в каком они ходят между устройствами.
        exec("CREATE TABLE IF NOT EXISTS marks (profile TEXT, source TEXT, kind TEXT, key TEXT, json TEXT, at INTEGER, PRIMARY KEY (profile, source, kind, key)) WITHOUT ROWID;")
        exec("CREATE TABLE IF NOT EXISTS titles (key TEXT PRIMARY KEY, json TEXT, at INTEGER) WITHOUT ROWID;")
    }

    deinit { sqlite3_close(db) }

    // MARK: Каталог

    func channels(source: String, profile: String) -> [ChannelItem] {
        queue.sync {
            let favorites = ids("SELECT id FROM favorites WHERE profile = ?;", [profile])
            var out: [ChannelItem] = []
            query("""
            SELECT id, name, grp, url, logo, tvg, catchup, hidden, locked, archiveKind, archiveTemplate, archiveDays, headers, shift, number, rid, cat
            FROM channels WHERE source = ? ORDER BY rowid;
            """, [source]) { row in
                let id = text(row, 0)
                out.append(ChannelItem(id: id, name: text(row, 1), group: text(row, 2), url: text(row, 3), logo: text(row, 4),
                    tvgId: text(row, 5), catchup: flag(row, 6), favorite: favorites.contains(id), hidden: flag(row, 7), locked: flag(row, 8),
                    archiveKind: text(row, 9), archiveTemplate: text(row, 10), archiveDays: int(row, 11),
                    headers: Self.headers(text(row, 12)), epgShift: int(row, 13), number: int(row, 14), rid: text(row, 15), cat: text(row, 16)))
            }
            return out
        }
    }

    func movies(source: String, profile: String) -> [MovieItem] {
        queue.sync {
            let watched = ids("SELECT id FROM watched WHERE profile = ?;", [profile])
            let favorites = ids("SELECT id FROM favorites WHERE profile = ?;", [profile])
            var out: [MovieItem] = []
            query("SELECT id, name, grp, url, poster, plot, series, headers, rid FROM movies WHERE source = ? ORDER BY rowid;", [source]) { row in
                let id = text(row, 0)
                out.append(MovieItem(id: id, name: text(row, 1), group: text(row, 2), url: text(row, 3), poster: text(row, 4),
                    plot: text(row, 5), series: flag(row, 6), watched: watched.contains(id), position: 0, headers: Self.headers(text(row, 7)),
                    rid: text(row, 8), favorite: favorites.contains(id)))
            }
            return out
        }
    }

    /// Пустая часть (nil) остаётся прежней: сбой в фильмах не должен стирать фильмы.
    func save(source: String, channels: [ChannelItem]?, films: [MovieItem]?, shows: [MovieItem]?) {
        queue.sync {
            exec("BEGIN IMMEDIATE;")
            if let channels {
                var hidden = Set<String>(), locked = Set<String>()
                query("SELECT id, hidden, locked FROM channels WHERE source = ? AND (hidden = 1 OR locked = 1);", [source]) { row in
                    if flag(row, 1) { hidden.insert(text(row, 0)) }
                    if flag(row, 2) { locked.insert(text(row, 0)) }
                }
                run("DELETE FROM channels WHERE source = ?;", [source])
                insert("INSERT OR IGNORE INTO channels VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?);", channels) { stmt, item in
                    bind(stmt, 1, source); bind(stmt, 2, item.id); bind(stmt, 3, item.name); bind(stmt, 4, item.group)
                    bind(stmt, 5, item.url); bind(stmt, 6, item.logo); bind(stmt, 7, item.tvgId); bind(stmt, 8, item.catchup)
                    bind(stmt, 9, hidden.contains(item.id)); bind(stmt, 10, item.locked || locked.contains(item.id))
                    bind(stmt, 11, item.archiveKind ?? ""); bind(stmt, 12, item.archiveTemplate ?? "")
                    sqlite3_bind_int(stmt, 13, Int32(clamping: item.archiveDays ?? 0)); bind(stmt, 14, Self.encode(item.headers))
                    sqlite3_bind_int(stmt, 15, Int32(clamping: item.epgShift ?? 0)); sqlite3_bind_int(stmt, 16, Int32(clamping: item.number ?? 0))
                    bind(stmt, 17, item.rid ?? ""); bind(stmt, 18, item.cat ?? "")
                }
            }
            for (items, series) in [(films, "0"), (shows, "1")] {
                guard let items else { continue }
                run("DELETE FROM movies WHERE source = ? AND series = CAST(? AS INTEGER);", [source, series])
                insert("INSERT OR IGNORE INTO movies VALUES (?,?,?,?,?,?,?,?,?,?);", items) { stmt, item in
                    bind(stmt, 1, source); bind(stmt, 2, item.id); bind(stmt, 3, item.name); bind(stmt, 4, item.group)
                    bind(stmt, 5, item.url); bind(stmt, 6, item.poster); bind(stmt, 7, item.plot); bind(stmt, 8, item.series)
                    bind(stmt, 9, Self.encode(item.headers)); bind(stmt, 10, item.rid ?? "")
                }
            }
            exec("COMMIT;")
        }
    }

    func protect(source: String, channel: ChannelItem) {
        queue.async { [self] in
            run("UPDATE channels SET hidden = CAST(? AS INTEGER), locked = CAST(? AS INTEGER) WHERE source = ? AND id = ?;",
                [channel.hidden ? "1" : "0", channel.locked ? "1" : "0", source, channel.id])
        }
    }

    func delete(source: String) {
        queue.async { [self] in
            run("DELETE FROM channels WHERE source = ?;", [source])
            run("DELETE FROM movies WHERE source = ?;", [source])
            run("DELETE FROM programmes WHERE source = ?;", [source])
            for table in ["favorites", "watched"] { run("DELETE FROM \(table) WHERE instr(id, ?) = 1;", [source + "|"]) }
            run("DELETE FROM marks WHERE source = ?;", [source])
            trim()
        }
    }

    // MARK: Личное

    func favorite(profile: String, id: String, _ on: Bool, at: Double = Date().timeIntervalSince1970 * 1000) {
        queue.async { [self] in
            if on { run("INSERT OR IGNORE INTO favorites VALUES (?, ?, CAST(? AS INTEGER));", [profile, id, String(Int64(at))]) }
            else { run("DELETE FROM favorites WHERE profile = ? AND id = ?;", [profile, id]) }
        }
    }

    /// Избранное источника: ключ на устройстве → когда добавлено.
    func favorites(profile: String, prefix: String) -> [String: Int64] {
        queue.sync {
            var out = [String: Int64]()
            query("SELECT id, at FROM favorites WHERE profile = ? AND instr(id, ?) = 1;", [profile, prefix]) { out[text($0, 0)] = sqlite3_column_int64($0, 1) }
            return out
        }
    }

    // MARK: История

    func mark(profile: String, source: String, kind: String, item: [String: Any]) {
        guard let data = try? JSONSerialization.data(withJSONObject: item) else { return }
        let key = AccountMerge.key(item), at = AccountMerge.at(item)
        queue.async { [self] in
            run("INSERT OR REPLACE INTO marks VALUES (?,?,?,?,?,CAST(? AS INTEGER));", [profile, source, kind, key, String(decoding: data, as: UTF8.self), String(at)])
        }
    }

    func unmark(profile: String, source: String, kind: String, keys: [String]) {
        queue.async { [self] in
            for key in keys { run("DELETE FROM marks WHERE profile = ? AND source = ? AND kind = ? AND key = ?;", [profile, source, kind, key]) }
        }
    }

    func marks(profile: String, source: String, kind: String) -> [[String: Any]] {
        queue.sync {
            var out = [[String: Any]]()
            query("SELECT json FROM marks WHERE profile = ? AND source = ? AND kind = ? ORDER BY at DESC LIMIT 200;", [profile, source, kind]) { row in
                if let item = try? JSONSerialization.jsonObject(with: Data(text(row, 0).utf8)) as? [String: Any] { out.append(item) }
            }
            return out
        }
    }

    func clearMarks(profile: String, source: String) {
        queue.async { [self] in run("DELETE FROM marks WHERE profile = ? AND source = ?;", [profile, source]) }
    }

    // MARK: Описания фильмов

    func title(_ key: String) -> Data? {
        queue.sync {
            var found: Data?
            query("SELECT json FROM titles WHERE key = ? AND at > CAST(? AS INTEGER);", [key, String(Int(Date().timeIntervalSince1970) - 30 * 86_400)]) { found = Data(text($0, 0).utf8) }
            return found
        }
    }

    func saveTitle(_ key: String, _ data: Data) {
        queue.async { [self] in run("INSERT OR REPLACE INTO titles VALUES (?,?,CAST(? AS INTEGER));", [key, String(decoding: data, as: UTF8.self), String(Int(Date().timeIntervalSince1970))]) }
    }

    func watched(profile: String, id: String) { mark("watched", profile, id, true) }

    private func mark(_ table: String, _ profile: String, _ id: String, _ on: Bool) {
        queue.async { [self] in
            run(on ? "INSERT OR IGNORE INTO \(table) VALUES (?, ?);" : "DELETE FROM \(table) WHERE profile = ? AND id = ?;", [profile, id])
        }
    }

    func forget(profile: String) {
        queue.async { [self] in
            for table in ["favorites", "watched", "marks"] { run("DELETE FROM \(table) WHERE profile = ?;", [profile]) }
        }
    }

    /// Избранное и просмотренное источника переходят к другому профилю.
    func handOver(prefix: String, from: String, to: String) {
        queue.async { [self] in
            for table in ["favorites", "watched"] {
                run("UPDATE OR REPLACE \(table) SET profile = ? WHERE profile = ? AND instr(id, ?) = 1;", [to, from, prefix])
            }
        }
    }

    // MARK: Телепрограмма

    /// Передачи, которые пересекают хотя бы один из промежутков. Описание коротко: полное читается вместе с каналом.
    func guide(source: String, windows: [ClosedRange<Double>]) -> [String: [ProgrammeItem]] {
        var out: [String: [ProgrammeItem]] = [:]
        for window in windows {
            queue.sync {
                query("SELECT channel, start, stop, title, substr(detail, 1, 240), event FROM programmes WHERE source = ? AND stop > CAST(? AS INTEGER) AND start < CAST(? AS INTEGER);",
                      [source, String(Int(window.lowerBound)), String(Int(window.upperBound))]) { row in
                    let item = programme(row)
                    if out[item.channelId]?.contains(where: { $0.start == item.start }) != true { out[item.channelId, default: []].append(item) }
                }
            }
        }
        for key in out.keys { out[key] = Self.unique(out[key] ?? []) }
        return out
    }

    func guide(source: String, channel: String) -> [ProgrammeItem] {
        queue.sync {
            var out: [ProgrammeItem] = []
            query("SELECT channel, start, stop, title, detail, event FROM programmes WHERE source = ? AND channel = ? ORDER BY start;", [source, channel]) {
                out.append(programme($0))
            }
            return Self.unique(out)
        }
    }

    /// Несколько источников программы дают одну передачу с разницей в минуты: оставляем одну.
    static func unique(_ items: [ProgrammeItem]) -> [ProgrammeItem] {
        var out = [ProgrammeItem]()
        out.reserveCapacity(items.count)
        for item in items.sorted(by: { $0.start < $1.start }) {
            if let last = out.last, item.start < last.stop,
               item.start - last.start < 300 || item.title.caseInsensitiveCompare(last.title) == .orderedSame {
                // Из двух берём с описанием.
                if last.detail.isEmpty && !item.detail.isEmpty { out[out.count - 1] = item }
                continue
            }
            out.append(item)
        }
        return out
    }

    /// Новая программа заменяет будущее; прошлое остаётся для архива.
    func clearUpcoming(source: String) {
        queue.sync { run("DELETE FROM programmes WHERE source = ? AND stop > CAST(? AS INTEGER);", [source, String(Int(Date().timeIntervalSince1970))]) }
    }

    func add(source: String, programmes: [ProgrammeItem]) {
        queue.sync {
            exec("BEGIN IMMEDIATE;")
            insert("INSERT OR REPLACE INTO programmes VALUES (?,?,?,?,?,?,?);", programmes) { stmt, item in
                bind(stmt, 1, source); bind(stmt, 2, item.channelId)
                sqlite3_bind_int64(stmt, 3, Int64(item.start)); sqlite3_bind_int64(stmt, 4, Int64(item.stop))
                bind(stmt, 5, item.title); bind(stmt, 6, item.detail); bind(stmt, 7, item.id)
            }
            exec("COMMIT;")
        }
    }

    /// Старое удаляется, журнал базы обрезается: место на диске возвращается сразу. Базу не пересобираем — это её заперло бы.
    func finishGuide(source: String, before: Double) {
        queue.sync {
            run("DELETE FROM programmes WHERE source = ? AND stop < CAST(? AS INTEGER);", [source, String(Int(before))])
            trim()
        }
    }

    func clearGuide(source: String) {
        queue.sync { run("DELETE FROM programmes WHERE source = ?;", [source]); trim() }
    }

    func guideCount(source: String) -> Int {
        queue.sync {
            var count = 0
            query("SELECT COUNT(*) FROM programmes WHERE source = ?;", [source]) { count = int($0, 0) }
            return count
        }
    }

    /// Место на диске: база вместе с журналом.
    func size() -> Int64 {
        ["", "-wal"].reduce(0) { sum, suffix in
            let size = (try? FileManager.default.attributesOfItem(atPath: path + suffix))?[.size] as? NSNumber
            return sum + (size?.int64Value ?? 0)
        }
    }

    private func trim() { exec("PRAGMA wal_checkpoint(TRUNCATE);") }

    private func programme(_ row: OpaquePointer?) -> ProgrammeItem {
        let channel = text(row, 0), start = sqlite3_column_int64(row, 1)
        // Последняя часть ключа — номер передачи у портала, он нужен архиву.
        return ProgrammeItem(id: channel + "|" + String(start) + "|" + text(row, 5), channelId: channel, title: text(row, 3),
                             start: Double(start), stop: Double(sqlite3_column_int64(row, 2)), detail: text(row, 4))
    }

    // MARK: SQLite

    private static func headers(_ text: String) -> [String: String]? {
        text.isEmpty ? nil : try? JSONDecoder().decode([String: String].self, from: Data(text.utf8))
    }

    private static func encode(_ headers: [String: String]?) -> String {
        guard let headers, !headers.isEmpty, let data = try? JSONEncoder().encode(headers) else { return "" }
        return String(decoding: data, as: UTF8.self)
    }

    private func version() -> Int {
        var value = 0
        query("PRAGMA user_version;", []) { value = int($0, 0) }
        return value
    }

    private func ids(_ sql: String, _ values: [String]) -> Set<String> {
        var out = Set<String>()
        query(sql, values) { out.insert(text($0, 0)) }
        return out
    }

    private func exec(_ sql: String) { sqlite3_exec(db, sql, nil, nil, nil) }

    private func query(_ sql: String, _ values: [String], _ each: (OpaquePointer?) -> Void) {
        var stmt: OpaquePointer?
        guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else { return }
        defer { sqlite3_finalize(stmt) }
        for (i, value) in values.enumerated() { bind(stmt, Int32(i + 1), value) }
        while sqlite3_step(stmt) == SQLITE_ROW { each(stmt) }
    }

    private func run(_ sql: String, _ values: [String]) { query(sql, values) { _ in } }

    private func insert<T>(_ sql: String, _ items: [T], _ fill: (OpaquePointer?, T) -> Void) {
        var stmt: OpaquePointer?
        guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else { return }
        defer { sqlite3_finalize(stmt) }
        for item in items {
            fill(stmt, item)
            sqlite3_step(stmt)
            sqlite3_reset(stmt)
        }
    }

    private func bind(_ stmt: OpaquePointer?, _ index: Int32, _ value: String) {
        sqlite3_bind_text(stmt, index, value, -1, unsafeBitCast(-1, to: sqlite3_destructor_type.self))
    }
    private func bind(_ stmt: OpaquePointer?, _ index: Int32, _ value: Bool) { sqlite3_bind_int(stmt, index, value ? 1 : 0) }

    private func text(_ stmt: OpaquePointer?, _ index: Int32) -> String {
        guard let c = sqlite3_column_text(stmt, index) else { return "" }
        return String(cString: c)
    }
    private func int(_ stmt: OpaquePointer?, _ index: Int32) -> Int { Int(sqlite3_column_int64(stmt, index)) }
    private func flag(_ stmt: OpaquePointer?, _ index: Int32) -> Bool { sqlite3_column_int(stmt, index) == 1 }
}
