// Copyright (C) 2026 YAi. All rights reserved.
import SwiftUI
import AVKit

extension String {
    func matchesQuery(_ value: String) -> Bool {
        value.isEmpty || range(of: value, options: [.caseInsensitive, .diacriticInsensitive], locale: .current) != nil
    }
}

struct QuickSections: View {
    @EnvironmentObject var store: AppStore
    @AppStorage("showSport") private var showSport = false
    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 10) {
                entry("favorites","heart.fill") { ChannelCollection(mode: "favorites") }
                entry("recent","clock") { ChannelCollection(mode: "recent") }
                if showSport { entry("sport","figure.run") { SportView() } }
                entry("multi","square.grid.2x2") { MultiScreen() }
                entry("remote","appletvremote.gen1") { RemoteView() }
                entry("local","folder") { LocalFilesView() }
                entry("audio","slider.horizontal.3") { ScrollView { EqualizerPanel() }.background(CanvasBackground()).navigationTitle(store.t("audio")) }
            }
        }.accessibilityIdentifier("quick-sections")
    }

    private func entry<Destination: View>(_ key: String, _ symbol: String, @ViewBuilder destination: () -> Destination) -> some View {
        NavigationLink(destination: destination()) {
            Label(store.t(key), systemImage: symbol).font(Onest.captionB).padding(12).glass(22)
        }.buttonStyle(.plain).accessibilityIdentifier("quick-" + key)
    }
}

struct ChannelCollection: View {
    @EnvironmentObject var store: AppStore
    let mode: String

    @AppStorage("favoriteRows") private var favoriteRows = false
    @State private var groups = [ChannelLists.Part]()
    @State private var loading = true
    @State private var minute = 0

    private func reload() async {
        let index = store.index
        let recent = store.recent
        let guide = store.guideIndex
        let selection = mode
        let now = Date().timeIntervalSince1970
        let result = await Task.detached(priority: .userInitiated) { () -> [ChannelLists.Part] in
            if selection == "recent" {
                let items = recent.compactMap { index.byID[$0] }
                return items.isEmpty ? [] : [ChannelLists.Part(id: 0, name: "", items: items)]
            }
            if selection == "favorites" { return ChannelLists.parts(index.favorites, category: ChannelLists.favorites, order: "default") }
            var sections = [String: [ChannelItem]]()
            let sports = ["sport","спорт","football","футбол","hockey","хоккей","tennis"]
            for item in index.channels {
                let event = guide[item.id]?.first { $0.start <= now && now < $0.stop }
                let fields = [item.group, item.name, event?.title ?? ""].joined(separator: " ")
                guard sports.contains(where: { fields.matchesQuery($0) }) else { continue }
                sections[item.group,default: []].append(item)
            }
            let names = index.names.filter { sections[$0] != nil }
            return names.enumerated().map { ChannelLists.Part(id: $0, name: $1, items: sections[$1] ?? []) }
        }.value
        if !Task.isCancelled { groups = result; loading = false }
    }

    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading) {
                if loading { ProgressView() }
                else if groups.isEmpty { Text(store.t(mode == "favorites" ? "favorites_hint" : "empty")).foregroundStyle(store.palette.secondary).padding() }
                // Очередь — всё, что на экране: плеер идёт дальше своей категории.
                let everything = groups.flatMap(\.items)
                if mode == "favorites" && !groups.isEmpty { FavoriteViewButton().frame(maxWidth: .infinity, alignment: .trailing) }
                if mode == "favorites" && !favoriteRows {
                    FavoriteTiles(channels: everything, idPrefix: "collection-") { store.openChannel($0, from: everything) }
                } else if mode == "favorites" {
                    ForEach(groups) { part in
                        if !part.name.isEmpty { Text(store.groupName(part.name)).font(Onest.title3).accessibilityAddTraits(.isHeader).accessibilityIdentifier("favorite-heading") }
                        ForEach(part.items) { ch in
                            Button { store.openChannel(ch, from: everything) } label: {
                                HStack { StationIcon(channel: ch); VStack(alignment: .leading, spacing: 4) { Text(ch.name).bold(); ProgrammeSummary(channel: ch) }; Spacer() }.padding(10).glass()
                            }.buttonStyle(.plain).accessibilityIdentifier("collection-" + ch.id)
                        }
                    }
                } else { ForEach(groups) { part in
                    if !part.name.isEmpty { Text(store.groupName(part.name)).font(Onest.title3).accessibilityAddTraits(.isHeader).accessibilityIdentifier("favorite-heading") }
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 150))]) {
                        ForEach(part.items) { ch in
                            Button { store.openChannel(ch, from: everything) } label: {
                                VStack(alignment: .leading) {
                                    StationIcon(channel: ch)
                                    Text(ch.name).bold().lineLimit(2)
                                    ProgrammeSummary(channel: ch)
                                }.padding(12).frame(maxWidth: .infinity, minHeight: 125, alignment: .leading).glass()
                            }.buttonStyle(.plain).accessibilityIdentifier("collection-" + ch.id)
                        }
                    }
                } }
            }.padding()
        }.navigationTitle(store.t(mode)).background(CanvasBackground())
        .task(id: [mode, store.index.identity.uuidString, store.guideRevision.uuidString, String(minute)] + store.recent) {
            await reload()
        }
        .task(id: mode) {
            guard mode == "sport" else { return }
            while !Task.isCancelled {
                do { try await Task.sleep(nanoseconds: 60_000_000_000) } catch { return }
                minute += 1
            }
        }
    }
}

struct MultiScreen: View {
    @EnvironmentObject var store: AppStore
    @State private var selected: [ChannelItem] = []
    @State private var audible: String?
    @State private var sources = [ChannelItem]()
    var body: some View {
        VStack {
            LazyVGrid(columns: Array(repeating: GridItem(.flexible()), count: selected.count < 2 ? 1 : 2)) {
                ForEach(selected) { item in
                    VideoTile(item: item, audible: audible == item.id)
                        .onTapGesture { audible = item.id }
                        .accessibilityLabel(item.name)
                        .accessibilityAddTraits(.isButton)
                        .accessibilityAction { audible = item.id }
                }
            }
            if sources.isEmpty { Text(store.t("multiHint")).padding() }
            List(sources) { ch in
                let active = selected.contains { $0.id == ch.id }
                Button {
                    if active {
                        selected.removeAll { $0.id == ch.id }
                        if audible == ch.id { audible = selected.first?.id }
                    } else if selected.count < 4 {
                        selected.append(ch)
                        if audible == nil { audible = ch.id }
                    }
                } label: {
                    Label(ch.name, systemImage: active ? "checkmark.circle.fill" : "plus.circle")
                }.disabled(!active && selected.count >= 4)
            }.scrollContentBackground(.hidden)
        }.scrollContentBackground(.hidden).navigationTitle(store.t("multi")).background(CanvasBackground())
        .task(id: [store.index.identity.uuidString] + store.lockedGroups) {
            let index = store.index
            let blocked = Set(store.lockedGroups), closed = store.hasPin
            selected.removeAll { item in
                guard let updated = index.byID[item.id] else { return true }
                return store.needsPin(updated) || updated.url != item.url
            }
            if !selected.contains(where: { $0.id == audible }) { audible = selected.first?.id }
            let filtered = await Task.detached {
                index.channels.filter { !(closed && ($0.locked || blocked.contains($0.group))) && $0.url.lowercased().contains(".m3u8") }
            }.value
            if !Task.isCancelled { sources = filtered }
        }
    }
}

private struct VideoTile: View {
    let item: ChannelItem
    let audible: Bool
    @State private var player = AVPlayer()
    var body: some View {
        PlayerLayerSurface(player: player, gravity: .resizeAspect) { _ in }
            .aspectRatio(16/9, contentMode: .fit)
            .overlay(alignment: .bottomLeading) {
                Label(item.name, systemImage: audible ? "speaker.wave.2" : "speaker.slash")
                    .font(Onest.caption).foregroundStyle(.white).padding(5).background(.black.opacity(0.6))
            }
            .onAppear {
                if let url = URL(string: item.url) {
                    player.replaceCurrentItem(with: AVPlayerItem(asset: AppStore.asset(url, headers: item.headers ?? [:])))
                    player.isMuted = !audible
                    player.play()
                }
            }
            .onChange(of: audible) { player.isMuted = !$0 }
            .onDisappear { player.pause(); player.replaceCurrentItem(with: nil) }
    }
}

/// Избранное «Плиткой»: крупно значок, что идёт и сколько осталось, по категориям.
struct FavoriteTiles: View {
    @EnvironmentObject var store: AppStore
    let channels: [ChannelItem]
    var idPrefix = "live-"
    let open: (ChannelItem) -> Void

    var body: some View {
        LazyVStack(alignment: .leading, spacing: 12) {
            ForEach(ChannelLists.parts(channels, category: ChannelLists.favorites, order: "default")) { part in
                if !part.name.isEmpty {
                    Text(store.groupName(part.name)).font(Onest.title3).foregroundStyle(store.palette.text)
                        .accessibilityAddTraits(.isHeader).accessibilityIdentifier("favorite-heading")
                }
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 155, maximum: 280), spacing: 12)], spacing: 12) {
                    ForEach(part.items) { channel in tile(channel) }
                }
            }
        }
    }

    private func tile(_ channel: ChannelItem) -> some View {
        Button { open(channel) } label: {
            TimelineView(.periodic(from: Date(timeIntervalSinceReferenceDate: 0), by: 60)) { context in
                let event = store.currentProgramme(channel.id)
                let now = context.date.timeIntervalSince1970
                VStack(alignment: .leading, spacing: 7) {
                    ChannelLogo(channel: channel, width: 110, height: 62).frame(maxWidth: .infinity)
                    Text(channel.name).font(Onest.subheadlineB).lineLimit(1)
                    if let event {
                        Text(event.title).font(Onest.caption).foregroundStyle(store.palette.secondary).lineLimit(2)
                        ProgressView(value: min(1, max(0, (now - event.start) / max(1, event.stop - event.start)))).tint(Theme.accent)
                        Text(store.t("minutes_left", String(max(0, Int((event.stop - now) / 60))))).font(Onest.caption2).foregroundStyle(store.palette.accent)
                    }
                }
                .padding(12).frame(maxWidth: .infinity, minHeight: 172, alignment: .topLeading)
                .foregroundStyle(store.palette.text).glass(20).contentShape(Rectangle())
            }
        }
        .buttonStyle(.plain).hoverEffect(.highlight).id(channel.id).accessibilityIdentifier(idPrefix + channel.id)
        .contextMenu { Button { store.toggleFavorite(channel) } label: { Label(store.t("favorites"), systemImage: "heart.slash") } }
    }
}

/// Кнопка «Рядами / Плиткой» над избранным.
struct FavoriteViewButton: View {
    @EnvironmentObject var store: AppStore
    @AppStorage("favoriteRows") private var rows = false

    var body: some View {
        Button { rows.toggle() } label: {
            Label(store.t(rows ? "fav_tiles" : "fav_rows"), systemImage: rows ? "square.grid.2x2" : "list.bullet")
        }.buttonStyle(GlassChip()).accessibilityIdentifier("favorite-view")
    }
}
