// Copyright (C) 2026 YAi. All rights reserved.
import SwiftUI

/// Списки каналов для «Эфира», VIZO и избранного: один порядок везде, и плеер листает то же, что на экране.
enum ChannelLists {
    static let all = "", favorites = "__fav", recent = "__recent", archive = "__archive"
    static let orders = [("default", "look_sort_default"), ("number", "look_sort_number"), ("name", "look_sort_name"),
                         ("frequency", "look_sort_frequency"), ("quality", "look_sort_quality")]

    static func list(_ index: CatalogIndex, category: String, query: String = "", order: String = "default",
                     recent: [String], archiveOnly: Bool = false) -> [ChannelItem] {
        var list: [ChannelItem]
        switch category {
        case all: list = index.channels
        case favorites: list = index.favorites
        case self.recent: list = recent.compactMap { index.byID[$0] }
        case archive: list = index.archived
        default: list = index.groups[category] ?? []
        }
        if archiveOnly { list = list.filter(\.catchup) }
        if !query.isEmpty { list = list.filter { $0.name.matchesQuery(query) } }
        guard category != self.recent else { return list }
        func byName(_ a: ChannelItem, _ b: ChannelItem) -> Bool { a.name.localizedCaseInsensitiveCompare(b.name) == .orderedAscending }
        switch order {
        case "name": list.sort(by: byName)
        case "number": list.sort { number($0) < number($1) }
        case "frequency":
            let seen = Dictionary(recent.enumerated().map { ($1, $0) }, uniquingKeysWith: { first, _ in first })
            list.sort { (seen[$0.id] ?? Int.max) < (seen[$1.id] ?? Int.max) }
        case "quality":
            let ranked = list.map { ($0, quality($0.name)) }
            list = ranked.sorted { $0.1 != $1.1 ? $0.1 < $1.1 : byName($0.0, $1.0) }.map(\.0)
        default: break
        }
        return list
    }

    private static func number(_ channel: ChannelItem) -> Int { (channel.number ?? 0) > 0 ? channel.number! : Int.max }

    static func quality(_ name: String) -> Int {
        let value = name.uppercased()
        if value.contains("4K") || value.contains("UHD") { return 0 }
        if value.contains("FHD") || value.contains("1080") { return 1 }
        if value.contains("HD") { return 2 }
        return value.contains("SD") ? 3 : 4
    }

    struct Part: Identifiable {
        let id: Int
        let name: String
        var items: [ChannelItem]
    }

    /// Избранное стоит по категориям: над каждой её название. Свой порядок каналов названия отменяет.
    static func parts(_ list: [ChannelItem], category: String, order: String) -> [Part] {
        guard category == favorites, order == "default" else { return [Part(id: 0, name: "", items: list)] }
        var parts: [Part] = []
        for item in list {
            if parts.last?.name == item.group { parts[parts.count - 1].items.append(item) }
            else { parts.append(Part(id: parts.count, name: item.group, items: [item])) }
        }
        return parts
    }
}

/// Круглая стеклянная кнопка со значком.
struct GlassIcon: View {
    @EnvironmentObject var store: AppStore
    let symbol: String
    var size: CGFloat = 44
    var body: some View {
        Image(systemName: symbol).font(.system(size: size * 0.40, weight: .medium)).foregroundStyle(store.palette.text)
            .frame(width: size, height: size).glass(size / 2).contentShape(Circle())
    }
}

/// Строка стеклянного меню.
struct GlassRow: View {
    @EnvironmentObject var store: AppStore
    let symbol: String
    let title: String
    var value: String? = nil
    var body: some View {
        HStack(spacing: 14) {
            Image(systemName: symbol).font(.system(size: 17, weight: .medium)).foregroundStyle(VizoStyle.mint)
                .frame(width: 36, height: 36).background(VizoStyle.chip, in: RoundedRectangle(cornerRadius: 11, style: .continuous))
            Text(title).font(Onest.headline).foregroundStyle(store.palette.text).multilineTextAlignment(.leading)
            Spacer(minLength: 6)
            if let value { Text(value).font(Onest.subheadline).foregroundStyle(VizoStyle.mint).lineLimit(1) }
            else { Image(systemName: "chevron.right").font(.system(size: 13, weight: .semibold)).foregroundStyle(store.palette.secondary) }
        }
        .padding(12).frame(minHeight: 60).glass(22).contentShape(Rectangle())
    }
}
