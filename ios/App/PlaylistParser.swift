// Copyright (C) 2026 YAi. All rights reserved.
import Foundation
import YAiCore

struct ParsedPlaylist {
    var channels: [ChannelItem] = []
    var movies: [MovieItem] = []
    var episodes: [String: [EpisodeItem]] = [:]
    var groups: [String] = []
    var guides: [String] = []
    var moviesFailed = false
    var seriesFailed = false
    var expiresAt: Double?
}

enum SourceFailure: Error { case code(String) }

/// Переводит ответ ядра в модели приложения. Разбор и сеть — в YAiCore, здесь только ключи с именем источника.
enum PlaylistParser {
    private static let chunk = 2_000

    static func convert(_ catalog: CoreCatalog, prefix: String, m3u: Bool = false) throws -> ParsedPlaylist {
        if !catalog.error.isEmpty { throw SourceFailure.code(catalog.error) }
        var result = ParsedPlaylist(groups: catalog.groups, guides: catalog.guideUrls,
                                    moviesFailed: catalog.moviesFailed, seriesFailed: catalog.seriesFailed,
                                    expiresAt: catalog.expiresAt > 0 ? Double(catalog.expiresAt) : nil)
        var seen = Set<String>()
        // У плейлиста нет номеров каналов: ключ — название и группа, повторы получают номер. Так же на Android и сайте.
        var repeats = [String: Int]()
        func stable(_ name: String, _ group: String?, _ kind: String, _ id: String) -> String {
            guard m3u else { return id }
            let base = name + "\u{1}" + (group ?? "")
            let count = (repeats[kind + base] ?? 0) + 1
            repeats[kind + base] = count
            return count == 1 ? base : base + "\u{1}#" + String(count)
        }
        let channels = catalog.channels
        result.channels.reserveCapacity(channels.count)
        for start in stride(from: 0, to: channels.count, by: chunk) {
            autoreleasepool {
                for ch in channels[start..<min(start + chunk, channels.count)] {
                    let id = prefix + ch.id
                    let rid = stable(ch.name, ch.group, "L", ch.id)
                    guard seen.insert(id).inserted else { continue }
                    result.channels.append(ChannelItem(
                        id: id, name: ch.name, group: named(ch.group, "yai-default-live"), url: ch.url ?? ch.cmd ?? "",
                        logo: ch.logo ?? "", tvgId: ch.tvgId ?? "", catchup: ch.catchup != nil,
                        favorite: false, hidden: false, locked: ch.adult, archiveKind: ch.catchup?.type.name,
                        archiveTemplate: ch.catchup?.source, archiveDays: ch.catchup.map { Int($0.days) },
                        headers: headers(ch.headers.asMap()), epgShift: Int(ch.epgShiftMinutes), number: ch.number.map { Int(truncating: $0) },
                        rid: rid, cat: m3u ? ch.group ?? "" : ch.categoryId ?? ch.group ?? ""))
                }
            }
        }
        let movies = catalog.movies
        for start in stride(from: 0, to: movies.count, by: chunk) {
            autoreleasepool {
                for item in movies[start..<min(start + chunk, movies.count)] {
                    let id = prefix + item.id
                    let rid = stable(item.name, item.group, "M", item.id)
                    guard seen.insert(id).inserted else { continue }
                    result.movies.append(MovieItem(
                        id: id, name: CoreBridge.shared.title(name: item.name, year: Int32(item.year?.intValue ?? 0)), group: named(item.group, "yai-default-movies"), url: item.url ?? item.cmd ?? "",
                        poster: item.poster ?? "", plot: about(item.year?.stringValue, item.rating, item.genre, item.plot),
                        series: false, watched: false, position: 0, headers: headers(item.headers.asMap()), rid: rid))
                }
            }
        }
        for show in catalog.series {
            let id = prefix + "show:" + show.id
            guard seen.insert(id).inserted else { continue }
            result.movies.append(MovieItem(
                id: id, name: CoreBridge.shared.title(name: show.name, year: Int32(show.year?.intValue ?? 0)), group: named(show.group, "yai-default-series"), url: "", poster: show.poster ?? "",
                plot: about(show.year?.stringValue, show.rating, show.genre, show.plot), series: true, watched: false, position: 0,
                rid: m3u ? show.name + "\u{1}" + (show.group ?? "") : show.id.hasPrefix("vod:") ? String(show.id.dropFirst(4)) : show.id))
            var list = [EpisodeItem](), known = Set<String>()
            for season in show.seasons {
                for episode in season.episodes where known.insert(episode.id).inserted {
                    list.append(EpisodeItem(id: prefix + episode.id, seriesId: id, season: Int(season.number), number: Int(episode.number),
                                            title: episode.title ?? "", url: episode.url ?? episode.cmd ?? "", headers: headers(episode.headers.asMap())))
                }
            }
            if !list.isEmpty { result.episodes[id] = list }
        }
        return result
    }

    private static func named(_ group: String?, _ fallback: String) -> String {
        guard let group, !group.isEmpty else { return fallback }
        return group
    }

    private static func headers(_ map: [String: String]) -> [String: String]? { map.isEmpty ? nil : map }

    private static func about(_ year: String?, _ rating: String?, _ genre: String?, _ plot: String?) -> String {
        let top = [year, genre, rating.flatMap { ["", "0", "0.0"].contains($0) ? nil : "★ " + $0 }].compactMap { $0 }.filter { !$0.isEmpty }.joined(separator: " · ")
        return [top, plot ?? ""].filter { !$0.isEmpty }.joined(separator: "\n")
    }
}

/// Принимает программу частями и сразу кладёт её в базу.
final class GuideWriter: NSObject, GuideSink, @unchecked Sendable {
    private let catalog: CatalogStore
    private let source: String
    private let prefix: String
    private var started: Bool
    private let now = Int64(Date().timeIntervalSince1970)
    /// Каналы, у которых есть программа сейчас или дальше: запасные адреса их не трогают.
    private(set) var filled = Set<String>()
    private(set) var count = 0

    init(catalog: CatalogStore, source: String, prefix: String = "", started: Bool = false) {
        self.catalog = catalog
        self.source = source
        self.prefix = prefix
        self.started = started
    }

    func rows(rows: [GuideRow]) {
        autoreleasepool {
            // Прежняя программа убирается только тогда, когда новая уже пришла.
            if !started { started = true; catalog.clearUpcoming(source: source) }
            count += rows.count
            catalog.add(source: source, programmes: rows.map { row in
                let channel = prefix + row.channel
                if row.stop > now { filled.insert(channel) }
                return ProgrammeItem(id: row.event, channelId: channel, title: row.title, start: Double(row.start), stop: Double(row.stop), detail: row.detail)
            })
        }
    }
}
