// Copyright (C) 2026 YAi. All rights reserved.
import Foundation

struct CatalogIndex {
    let identity = UUID()
    var channels = [ChannelItem]()
    var numbers = [String: Int]()
    var byID = [String: ChannelItem]()
    var groups = [String: [ChannelItem]]()
    /// Категории в порядке провайдера.
    var names = [String]()
    /// Избранное по порядку категорий: так его видно в списке и так его листает плеер.
    var favorites = [ChannelItem]()
    var archived = [ChannelItem]()
    var protectionGroups = [String]()
    var films = [MovieItem]()
    var shows = [MovieItem]()
    var filmGroups = [String]()
    var seriesGroups = [String]()
    var videos = [MovieItem]()
    var favoriteVideos = [MovieItem]()

    static func build(channels: [ChannelItem], movies: [MovieItem], hidden: Set<String>, order: [String], edit: PlaylistEdit, off: Set<String> = []) -> CatalogIndex {
        let channels = off.contains("live") ? [] : channels
        var result = CatalogIndex()
        var seen = Set<String>(), found = [String](), cats = [String: String]()
        for item in channels {
            if seen.insert(item.group).inserted { found.append(item.group) }
            guard !item.hidden && !hidden.contains(item.group), !edit.hiddenCats.contains(item.cat ?? ""), !edit.hidden.contains(item.rid ?? "") else { continue }
            if !edit.catOrder.isEmpty || !edit.order.isEmpty { cats[item.group] = item.cat }
            result.channels.append(item)
            result.numbers[item.id] = result.channels.count
            result.byID[item.id] = item
            result.groups[item.group, default: []].append(item)
            if item.catchup { result.archived.append(item) }
        }
        // Порядок из кабинета важнее порядка провайдера.
        for (name, cat) in cats { if let own = edit.order[cat] { result.groups[name] = PlaylistEdit.sorted(result.groups[name] ?? [], own) { $0.rid ?? "" } } }
        let known = order.filter { seen.contains($0) }
        let listed = Set(known)
        result.protectionGroups = known + found.filter { !listed.contains($0) }
        result.names = result.protectionGroups.filter { result.groups[$0] != nil }
        if !edit.catOrder.isEmpty { result.names = PlaylistEdit.sorted(result.names, edit.catOrder) { cats[$0] ?? $0 } }
        if !edit.catOrder.isEmpty || !edit.order.isEmpty {
            result.channels = result.names.flatMap { result.groups[$0] ?? [] }
            for (i, item) in result.channels.enumerated() { result.numbers[item.id] = i + 1 }
        }
        result.favorites = result.names.flatMap { name in (result.groups[name] ?? []).filter(\.favorite) }

        var films = Set<String>(), shows = Set<String>()
        for item in movies where !hidden.contains(item.group) && !off.contains(item.series ? "series" : "movies") {
            result.videos.append(item)
            if item.favorite { result.favoriteVideos.append(item) }
            if item.series {
                if shows.insert(item.group).inserted { result.seriesGroups.append(item.group) }
                result.shows.append(item)
            } else {
                if films.insert(item.group).inserted { result.filmGroups.append(item.group) }
                result.films.append(item)
            }
        }
        return result
    }
}
