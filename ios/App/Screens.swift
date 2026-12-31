// Copyright (C) 2026 YAi. All rights reserved.
import SwiftUI

struct HomeView: View {
    @EnvironmentObject var store: AppStore
    /// Каналы категорий рядами на главной; по умолчанию — плитки категорий, как на Android.
    @AppStorage("homeRows") private var expandRows = false

    var body: some View {
        let visible = store.visibleChannels()
        let byGroup = store.index.groups
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 16) {
                if visible.isEmpty { header }
                if visible.isEmpty { QuickSections() }
                if store.loading || !store.catalogReady { ProgressView() }
                if store.catalogReady && visible.isEmpty && store.visibleMovies().isEmpty {
                    Text(store.t("needSource")).foregroundStyle(store.palette.secondary).padding()
                    NavigationLink(store.t("sources")) { SourcesView() }
                        .accessibilityIdentifier("home-sources")
                    Button(store.t("demo")) { Task { await store.loadDemo() } }.disabled(store.loading)
                        .accessibilityIdentifier("load-demo")
                } else {
                    if !visible.isEmpty {
                        HomeHero(channels: Array(visible.prefix(5)))
                            .padding(.horizontal,-16).padding(.top,-16)
                            .overlay(alignment: .top) { header }
                    }
                    if !store.continues.isEmpty {
                        Text(store.t("vizo_continue")).font(Onest.headline)
                        ScrollView(.horizontal, showsIndicators: false) {
                            LazyHStack {
                                ForEach(store.continues) { item in
                                    NavigationLink { SeriesDetail(item: item, series: item.series) } label: {
                                        VStack(alignment: .leading) { PosterCard(label: item.name, art: item.poster); Text(item.name).font(Onest.caption).lineLimit(1) }.frame(width: 158)
                                    }.buttonStyle(.plain)
                                }
                            }
                        }.accessibilityIdentifier("home-continue")
                    }
                    if !visible.isEmpty { HomeCategories() }
                    let latest = store.recentChannels
                    if !latest.isEmpty {
                    Text(store.t("continue")).font(Onest.headline).foregroundStyle(store.palette.text)
                    ScrollView(.horizontal, showsIndicators: false) {
                        LazyHStack {
                            ForEach(latest) { ch in
                                channelChip(ch, latest)
                            }
                        }
                    }
                    }
                    if !visible.isEmpty { QuickSections() }
                    ForEach([false,true], id: \.self) { shows in
                        let titles = Array((shows ? store.index.shows : store.index.films).prefix(16))
                        if !titles.isEmpty {
                            Text(store.t(shows ? "series" : "movies")).font(Onest.headline)
                            ScrollView(.horizontal, showsIndicators: false) {
                                LazyHStack {
                                    ForEach(titles) { item in
                                        NavigationLink { SeriesDetail(item: item, series: shows) } label: {
                                            VStack(alignment: .leading) {
                                                PosterCard(label: item.name, art: item.poster)
                                                Text(item.name).font(Onest.caption).lineLimit(1)
                                            }.frame(width: 158)
                                        }.buttonStyle(.plain)
                                    }
                                }
                            }
                        }
                    }
                    ForEach(expandRows ? store.index.names : [], id: \.self) { group in
                        Text(store.groupName(group)).font(Onest.headline).foregroundStyle(store.palette.text)
                        ScrollView(.horizontal, showsIndicators: false) {
                            LazyHStack {
                                ForEach((byGroup[group] ?? []).prefix(20)) { ch in
                                    channelChip(ch, byGroup[group] ?? [])
                                }
                            }
                        }
                    }
                }
            }
            .padding()
        }
        .background(CanvasBackground())
    }

    private var header: some View { SectionHeader(name: "home") }

    private func channelChip(_ ch: ChannelItem, _ list: [ChannelItem]) -> some View {
        Button { store.openChannel(ch, from: list) } label: {
            VStack(alignment: .leading) {
                PosterCard(label: ch.name, art: ch.logo)
                Text(ch.name).font(Onest.caption).lineLimit(1)
            }.frame(width: 158)
        }.buttonStyle(.plain)
        .accessibilityIdentifier("channel-\(ch.id)")
    }
}

struct LiveView: View {
    @EnvironmentObject var store: AppStore
    @State private var query = ""
    @State private var group = ""
    @AppStorage("channelOrder") private var sort = "default"
    @AppStorage("tiles") private var tiles = false
    @AppStorage("vizoRows") private var rows = false
    @AppStorage("vizoBorder") private var borders = true
    @AppStorage("vizoArt") private var art = true
    @AppStorage("vizoGroups") private var groups = true
    @State private var preview: ChannelItem?
    @State private var schedule: ChannelItem?
    @State private var queuedChannel: ChannelItem?
    @Environment(\.verticalSizeClass) private var heightClass

    @State private var results: [ChannelItem] = []
    private var filtered: [ChannelItem] {
        group.isEmpty && query.isEmpty && sort == "default" ? store.index.channels : results
    }
    @State private var choices: String?

    private func option(_ title: String, _ key: String, sorting: Bool = false) -> some View {
        let active = sorting ? sort == key : group == key
        return Button {
            if sorting { sort = key } else { group = key }
            choices = nil
        } label: {
            Text(title).font(Onest.subheadlineB).padding(.horizontal, 14).frame(height: 44)
                .background { if active { Capsule().fill(Theme.accent.opacity(0.26)) } }.glass(22)
        }
        .accessibilityAddTraits(active ? .isSelected : [])
        .accessibilityIdentifier(sorting ? "sort-" + key : (key.isEmpty ? "category-all" : "category-option"))
    }

    private var choiceStrip: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            LazyHStack(spacing: 8) {
                if choices == "sort" {
                    ForEach(ChannelLists.orders, id: \.0) { item in option(store.t(item.1), item.0, sorting: true) }
                } else {
                    option(store.t("all"), "")
                    option(store.t("favorites"), "__fav")
                    option(store.t("recent"), "__recent")
                    if !store.index.archived.isEmpty { option(store.t("archive"), "__archive") }
                    if store.shell != "vizo" || groups {
                        ForEach(store.index.names, id: \.self) { name in option(store.groupName(name), name) }
                    }
                }
            }.padding(.horizontal)
        }.frame(height: 48).foregroundStyle(store.palette.text)
    }

    @ViewBuilder private var controls: some View {
            HStack(spacing: 8) {
                Button { choices = choices == "category" ? nil : "category" } label: {
                    Text(category + " · " + String(filtered.count)).font(Onest.subheadlineB).lineLimit(1)
                        .padding(.horizontal,15).frame(height: 44).foregroundStyle(Theme.onAccent).background(spectrum, in: Capsule())
                }.accessibilityIdentifier("live-category")
                Button { choices = choices == "sort" ? nil : "sort" } label: {
                    Text(store.t(sort == "default" ? "sort" : ChannelLists.orders.first { $0.0 == sort }?.1 ?? "sort")).lineLimit(1).font(Onest.captionB).padding(.horizontal,12).frame(height: 44).glass(22)
                }.accessibilityIdentifier("live-sort")
                if let channel = filtered.first {
                    Button { schedule = channel } label: { Image(systemName: "calendar").frame(width: 44,height: 44).glass(22) }
                        .accessibilityIdentifier("live-schedule").accessibilityLabel(store.t("program"))
                }
                Spacer(minLength: 0)
            }.foregroundStyle(store.palette.text).padding(.horizontal)
            if choices != nil { choiceStrip }
            TextField(store.t("search"), text: $query).padding(13).glass(15)
                .padding(.horizontal).accessibilityIdentifier("live-search")
    }

    var body: some View {
        VStack(alignment: .leading) {
            if store.mode != "lite" { SectionHeader(name: "live").padding(.horizontal) }
            controls
            if let current = preview.flatMap({ store.index.byID[$0.id] }) ?? filtered.first, store.mode != "lite", !store.showSettings, heightClass != .compact, store.canPreview(current) {
                OnAirPreview(channel: current).padding(.horizontal, 12)
                    .onChange(of: store.playing) { if $0 == nil { store.startPreview(current) } }
            }
            if store.mode != "lite" && (store.shell != "classic" ? !rows : tiles) {
                ScrollViewReader { proxy in
                ScrollView {
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: store.shell != "classic" ? 164 : 118))]) {
                        ForEach(filtered) { ch in
                            channelTile(ch).id(ch.id)
                        }
                    }.padding(.horizontal)
                }
                .onChange(of: store.returned) { _ in center(proxy) }
                }
            } else {
            ScrollViewReader { proxy in
            List {
            ForEach(ChannelLists.parts(filtered, category: group, order: sort)) { part in
            if !part.name.isEmpty {
                Text(store.groupName(part.name)).font(Onest.title3).foregroundStyle(store.palette.text)
                    .listRowSeparator(.hidden).listRowBackground(Color.clear)
                    .accessibilityAddTraits(.isHeader).accessibilityIdentifier("favorite-heading")
            }
            ForEach(part.items) { ch in
                Button {
                    preview = ch
                    store.openChannel(ch, from: filtered)
                } label: {
                    HStack {
                        StationIcon(channel: ch)
                        VStack(alignment: .leading, spacing: 5) {
                            Text(String(store.index.numbers[ch.id] ?? 0)).font(Onest.caption2).foregroundStyle(store.palette.secondary)
                            Text(ch.name).font(Onest.headline).foregroundStyle(store.palette.text)
                            ProgrammeSummary(channel: ch)
                        }
                        Spacer()
                        if ch.favorite { Image(systemName: "star.fill").foregroundStyle(store.palette.accent) }
                        if ch.catchup { Text(store.t("archive")).font(Onest.caption).foregroundStyle(store.palette.live) }
                    }
                }
                .listRowSeparator(.hidden)
                .listRowBackground(RoundedRectangle(cornerRadius: 16).fill((preview?.id ?? filtered.first?.id) == ch.id ? store.palette.accent.opacity(0.18) : Color.clear))
                .accessibilityIdentifier("live-\(ch.id)")
                .swipeActions {
                    Button(store.t("favorites")) { store.toggleFavorite(ch) }
                    Button(store.t("program")) { schedule = ch }.tint(store.palette.accent)
                }
                .id(ch.id)
            }
            }
            }
            .listStyle(.plain)
            .scrollContentBackground(.hidden)
            .onChange(of: store.returned) { _ in center(proxy) }
            }
            }
        }
        .task(id: [store.index.identity.uuidString, group, query, sort, group == "__recent" || sort == "frequency" ? store.recent.first ?? "" : ""]) {
            await searchChannels()
        }
        .fullScreenCover(item: $schedule, onDismiss: {
            if let queuedChannel { self.queuedChannel = nil; store.openChannel(queuedChannel, from: filtered) }
        }) { ch in
            NavigationStack { StationSchedule(channel: ch, playPreview: { queuedChannel = ch; schedule = nil }) }
        }
        .background(CanvasBackground())
    }

    /// После плеера список стоит на последнем просмотренном канале.
    private func center(_ proxy: ScrollViewProxy) {
        guard let last = store.recent.first, let channel = filtered.first(where: { $0.id == last }) else { return }
        preview = channel
        DispatchQueue.main.async { proxy.scrollTo(last, anchor: .center) }
    }

    private func channelTile(_ ch: ChannelItem) -> some View {
        ZStack(alignment: .topTrailing) {
            Button {
                preview = ch
                store.openChannel(ch, from: filtered)
            } label: {
                VStack(alignment: .leading) {
                    StationIcon(channel: ch)
                    Text(ch.name).bold().lineLimit(2)
                    ProgrammeSummary(channel: ch)
                }.padding(10).frame(maxWidth: .infinity, minHeight: 140, alignment: .leading)
                .background { if store.shell != "classic" && art { AsyncImage(url: URL(string: ch.logo)) { image in image.resizable().scaledToFit().opacity(0.18) } placeholder: { Color.clear } } }
                .background(store.palette.card.opacity(0.72), in: RoundedRectangle(cornerRadius: 16))
                .overlay(RoundedRectangle(cornerRadius: 16).stroke(Color.white.opacity(borders ? 0.23 : 0)))
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("live-" + ch.id)
            if ch.catchup {
                Button { schedule = ch } label: {
                    Image(systemName: "clock.arrow.circlepath").frame(width: 44,height: 44).glass(22)
                }.accessibilityLabel(store.t("archive")).accessibilityIdentifier("tile-archive-" + ch.id)
                    .padding(6)
            }
        }
        .contextMenu {
            Button(store.t("favorites")) { store.toggleFavorite(ch) }
            Button(store.t("program")) { schedule = ch }
        }
    }

    private var category: String {
        switch group {
        case "": return store.t("all")
        case "__fav": return store.t("favorites")
        case "__recent": return store.t("recent")
        case "__archive": return store.t("archive")
        default: return store.groupName(group)
        }
    }

    private func searchChannels() async {
        let key = group, needle = query, order = sort
        guard !key.isEmpty || !needle.isEmpty || order != "default" else { return }
        if !needle.isEmpty { try? await Task.sleep(nanoseconds: 160_000_000) }
        guard !Task.isCancelled else { return }
        let index = store.index
        let recent = store.recent
        let matches = await Task.detached {
            ChannelLists.list(index, category: key, query: needle, order: order, recent: recent)
        }.value
        if !Task.isCancelled { results = matches; preview = nil }
    }

}

struct GuideView: View {
    @EnvironmentObject var store: AppStore
    @State private var anchor = Date()
    @State private var query = ""
    @State private var archive = false
    @State private var schedule: ChannelItem?
    @State private var filter = "all"
    @State private var matches = [ChannelItem]()
    @State private var now = Date().timeIntervalSince1970
    private func guideSummary(_ channel: ChannelItem) -> some View {
        TimelineView(.periodic(from: Date(timeIntervalSinceReferenceDate: 0), by: 60)) { _ in
            VStack(alignment: .leading, spacing: 4) {
                if let event = store.currentProgramme(channel.id) {
                    HStack(spacing: 4) {
                        Text(store.t("nowPlaying"))
                        Text(Date(timeIntervalSince1970: event.start), style: .time)
                        Text("–")
                        Text(Date(timeIntervalSince1970: event.stop), style: .time)
                    }.foregroundStyle(Theme.accent).font(Onest.caption2B).lineLimit(1).minimumScaleFactor(0.7)
                    Text(channel.name + " · " + event.title).font(Onest.subheadlineB).lineLimit(2)
                } else { Text(channel.name).font(Onest.subheadlineB) }
            }
        }
    }

    private let hour: CGFloat = 155

    var body: some View {
        let start = floor(anchor.timeIntervalSince1970 / 3600) * 3600
        let channels = (query.isEmpty && !archive && filter == "all") ? store.index.channels : matches
        let currentDate = Date(timeIntervalSince1970: start)
        VStack(spacing: 10) {
            if store.mode != "lite" { SectionHeader(name: "guide") }
            HStack {
                if let current = channels.first {
                    StationIcon(channel: current)
                    guideSummary(current)
                }
                Spacer()
                Button(store.t("archive")) {
                    archive.toggle()
                    anchor = Date().addingTimeInterval(archive ? -10800 : 0)
                }.font(Onest.subheadlineB).foregroundStyle(archive ? Theme.accent : store.palette.text).accessibilityIdentifier("guide-archive")
            }
            TextField(store.t("search"), text: $query).padding(12).glass(15).accessibilityIdentifier("guide-search")
            ScrollView(.horizontal, showsIndicators: false) {
                HStack {
                    ForEach(["favorites","recent","all"], id: \.self) { key in
                        Button(store.t(key)) { filter = key }.font(Onest.subheadlineB).padding(.horizontal,14).frame(height: 42).background { if key == filter { Capsule().fill(Theme.accent.opacity(0.26)) } }.glass(22).accessibilityIdentifier("filter-" + key)
                    }
                    DatePicker("", selection: $anchor, displayedComponents: .date).labelsHidden().accessibilityLabel(store.t("guide"))
                }
            }
            HStack {
                Button(store.t("earlierSlot")) { anchor.addTimeInterval(-10800) }.accessibilityIdentifier("guide-prev")
                Button(store.t("liveNow")) { anchor = Date(); archive = false }.accessibilityIdentifier("guide-now")
                Button(store.t("laterSlot")) { anchor.addTimeInterval(10800) }.accessibilityIdentifier("guide-next")
                Spacer(minLength: 2)
                Text(currentDate.formatted(.dateTime.day().month(.abbreviated).locale(L10n.locale))).font(Onest.caption)
            }.buttonStyle(GlassChip())
            if channels.isEmpty { Text(store.t("empty")) }
            guideGrid(channels, start: start)
        }
        .padding(.horizontal, 12)
        .foregroundStyle(store.palette.text)
        .background(CanvasBackground())
        .task(id: [store.index.identity.uuidString, store.guideRevision.uuidString, query, filter, String(archive)]) { await searchGuide() }
        .task(id: anchor) {
            // В памяти только ближайшие сутки: другой день читается из базы.
            try? await Task.sleep(nanoseconds: 120_000_000)
            if !Task.isCancelled { await store.openGuide(at: anchor) }
        }
        .task {
            while !Task.isCancelled {
                now = Date().timeIntervalSince1970
                try? await Task.sleep(nanoseconds: 30_000_000_000)
            }
        }
        .sheet(item: $schedule) { ch in NavigationStack { StationSchedule(channel: ch) } }
    }

    @ViewBuilder private func timeMarker(_ start: Double) -> some View {
        if now >= start && now < start + 21600 {
            Text(Date(timeIntervalSince1970: now), style: .time)
                .font(Onest.caption2B.monospacedDigit())
                .foregroundStyle(.black)
                .frame(width: 76, height: 22)
                .background(Theme.accent, in: Capsule())
                .offset(x: 94 + CGFloat((now - start) / 3600) * hour - 38)
                .allowsHitTesting(false)
        }
    }

    private func guideGrid(_ channels: [ChannelItem], start: Double) -> some View {
            ScrollView(.horizontal) {
                VStack(alignment: .leading, spacing: 4) {
                    HStack(spacing: 0) {
                        ForEach(0..<6, id: \.self) { i in
                            let mark = start + Double(i) * 3600
                            Text(Date(timeIntervalSince1970: mark), style: .time)
                                .font(Onest.caption.monospacedDigit()).frame(width: hour, alignment: .leading)
                                .opacity(now >= start && now < start + 21600 && now > mark - 960 && now < mark + 2160 ? 0 : 1)
                        }
                    }.padding(.leading, 94)
                    .frame(height: 26)
                    .overlay(alignment: .leading) { timeMarker(start) }
                    ScrollView {
                        LazyVStack(spacing: 4) {
                            ForEach(channels) { ch in
                                HStack(spacing: 0) {
                                    Button { schedule = ch } label: {
                                        HStack(spacing: 5) {
                                            StationIcon(channel: ch)
                                            Text(ch.name).font(Onest.caption2B).lineLimit(3)
                                        }.frame(width: 94,alignment: .leading)
                                    }
                                    timeline(ch, start, now)
                                }
                            }
                        }
                    }
                }
            }
    }

    private func searchGuide() async {
        guard archive || !query.isEmpty || filter != "all" else { return }
        if !query.isEmpty { try? await Task.sleep(nanoseconds: 150_000_000) }
        guard !Task.isCancelled else { return }
        let recent = Set(store.recent)
        // Избранное идёт по категориям, как во всех списках.
        let channels = filter == "favorites" ? store.index.favorites : store.index.channels
        let events = store.guideIndex
        let mode = filter, needle = query
        let past = archive
        let result = await Task.detached {
            channels.filter { ch in
                if past && !ch.catchup { return false }
                if mode == "favorites" && !ch.favorite { return false }
                if mode == "recent" && !recent.contains(ch.id) { return false }
                return ch.name.matchesQuery(needle) || events[ch.id]?.contains { $0.title.matchesQuery(needle) } == true
            }
        }.value
        if !Task.isCancelled { matches = result }
    }

    private func timeline(_ ch: ChannelItem, _ start: Double, _ now: Double) -> some View {
        let end = start + 21600
        let list = (store.guideIndex[ch.id] ?? []).filter { $0.stop > start && $0.start < end && (!archive || $0.stop <= now) }
        return ZStack(alignment: .leading) {
            if list.isEmpty { Text(store.t("empty")).font(Onest.caption).foregroundStyle(store.palette.secondary) }
            ForEach(list) { item in
                let left = max(start, item.start)
                let width = CGFloat((min(end, item.stop) - left) / 3600) * hour
                let past = item.stop <= now
                Button {
                    if item.start > now { schedule = ch } else { store.openChannel(ch, programme: past ? item : nil, from: store.index.channels) }
                } label: {
                    VStack(alignment: .leading, spacing: 3) {
                        Text(item.title).font(Onest.captionB).lineLimit(2)
                        HStack(spacing: 2) {
                            Text(Date(timeIntervalSince1970: item.start), style: .time)
                            Text("–")
                            Text(Date(timeIntervalSince1970: item.stop), style: .time)
                        }.font(Onest.caption2).foregroundStyle(.secondary).lineLimit(1).minimumScaleFactor(0.7)
                    }
                    .padding(5)
                    .frame(width: max(1, width - 2), height: 66, alignment: .leading)
                    .background(item.start <= now && !past ? store.palette.accent.opacity(0.22) : store.palette.card.opacity(0.67))
                    .clipShape(RoundedRectangle(cornerRadius: 8))
                }
                .buttonStyle(.plain)
                .disabled(past && !ch.catchup)
                .accessibilityIdentifier("guide-" + item.id)
                .offset(x: CGFloat((left - start) / 3600) * hour)
            }
            if now >= start && now < end {
                Rectangle().fill(Theme.accent).frame(width: 2, height: 68)
                    .offset(x: CGFloat((now - start) / 3600) * hour).allowsHitTesting(false)
            }
        }.frame(width: hour * 6, height: 68, alignment: .leading)
    }
}

struct LibraryView: View {
    @EnvironmentObject var store: AppStore
    var series: Bool
    @State private var opened: MovieItem?
    @State private var group = ""
    @State private var search = ""

    private func categoryButton(_ title: String, _ key: String) -> some View {
        Button { group = key } label: {
            Text(title).font(Onest.subheadlineB).padding(.horizontal, 14)
                .frame(minHeight: 44).foregroundStyle(store.palette.text)
                .background { if group == key { Capsule().fill(Theme.accent.opacity(0.26)) } }
                .glass(22)
        }
        .accessibilityAddTraits(group == key ? .isSelected : [])
    }

    @State private var matches = [MovieItem]()
    @State private var searching = false

    var body: some View {
        VStack(alignment: .leading) {
            Text(series ? store.t("series") : store.t("movies")).font(Onest.titleB).foregroundStyle(store.palette.text).padding()
            let all = series ? store.index.shows : store.index.films
            TextField(store.t("search"), text: $search).padding(13).glass(15).padding(.horizontal)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack {
                    categoryButton(store.t(series ? "series" : "movies"), "")
                    categoryButton(store.t("latest"), "__new")
                    categoryButton(store.t("favorites"), "__fav")
                    ForEach(series ? store.index.seriesGroups : store.index.filmGroups, id: \.self) { category in
                        categoryButton(store.groupName(category), category)
                    }
                }.buttonStyle(.plain).padding(.horizontal)
            }
            let items = search.isEmpty && group.isEmpty ? all : matches
            if searching { ProgressView() } else if items.isEmpty {
                Text(store.t("empty")).foregroundStyle(store.palette.secondary).padding()
            } else {
                ScrollView {
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 120))]) {
                        ForEach(items) { item in
                            Button {
                                opened = item
                            } label: {
                                VStack {
                                    AsyncImage(url: URL(string: item.poster)) { image in
                                        image.resizable().scaledToFill()
                                    } placeholder: {
                                        ZStack { spectrum; Text(String(item.name.prefix(1))).font(Onest.largeTitleB).foregroundStyle(.white) }
                                    }.frame(height: 162).clipShape(RoundedRectangle(cornerRadius: 14))
                                    Text((item.watched ? "✓ " : "") + item.name).font(Onest.caption).foregroundStyle(store.palette.text).lineLimit(2)
                                }
                            }
                            .accessibilityIdentifier("movie-\(item.id)")
                        }
                    }
                    .padding()
                }
            }
        }
        .background(CanvasBackground())
        .task(id: [store.index.identity.uuidString, search, group, String(series)]) {
            guard !search.isEmpty || !group.isEmpty else { matches = []; searching = false; return }
            searching = true
            let input = series ? store.index.shows : store.index.films
            let needle = search
            let key = group
            if !needle.isEmpty { try? await Task.sleep(nanoseconds: 160_000_000) }
            guard !Task.isCancelled else { return }
            let result = await Task.detached {
                let found = input.filter { (key == "" || key == "__new" || (key == "__fav" ? $0.favorite : $0.group == key)) && $0.name.matchesQuery(needle) }
                return key == "__new" ? Array(found.suffix(100).reversed()) : found
            }.value
            if !Task.isCancelled { matches = result; searching = false }
        }
        .sheet(item: $opened) { item in
            SeriesDetail(item: item, series: series)
                .environmentObject(store)
        }
    }
}

struct SearchView: View {
    @State private var hits = ([ChannelItem](), [MovieItem]())
    @State private var searching = false
    @EnvironmentObject var store: AppStore
    @State private var query = ""

    var body: some View {
        VStack {
            TextField(store.t("search"), text: $query)
                .padding(14).glass(18).padding()
                .accessibilityIdentifier("global-search")
            List {
                if searching { ProgressView() }
                ForEach(query.isEmpty ? store.index.channels : hits.0) { ch in
                    Button { store.openChannel(ch, from: query.isEmpty ? store.index.channels : hits.0) } label: {
                        HStack { StationIcon(channel: ch); Text(ch.name).bold() }
                    }.foregroundStyle(store.palette.text)
                }.listRowBackground(Color.clear)
                ForEach(query.isEmpty ? store.index.videos : hits.1) { m in
                    NavigationLink(m.name) { SeriesDetail(item: m, series: m.series) }
                }.listRowBackground(Color.clear)
            }.scrollContentBackground(.hidden)
        }
        .navigationTitle(store.t("search"))
        .background(CanvasBackground())
        .task(id: [store.index.identity.uuidString, query]) {
            hits = ([], [])
            searching = !query.isEmpty
            guard searching else { return }
            try? await Task.sleep(nanoseconds: 180_000_000)
            guard !Task.isCancelled else { return }
            let needle = query, index = store.index
            let result = await Task.detached {
                (index.channels.filter { $0.name.matchesQuery(needle) },
                 index.videos.filter { $0.name.matchesQuery(needle) })
            }.value
            if !Task.isCancelled { hits = result; searching = false }
        }
    }
}

/// Плитки категорий на главной: на всю ширину, название крупно внутри, под ним число каналов.
struct HomeCategories: View {
    @EnvironmentObject var store: AppStore
    @Environment(\.horizontalSizeClass) private var width

    private static let tints = [0x1F6F66, 0x274B7A, 0x4A3A86, 0x7A3A5E, 0x7A5324, 0x2F6B3C]

    var body: some View {
        let count = width == .regular ? 4 : 2
        LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 12), count: count), spacing: 12) {
            ForEach(Array(store.index.names.enumerated()), id: \.element) { place, name in
                NavigationLink { VizoChannels(category: name, openGuide: { store.requestedTab = "guide" }) } label: {
                    VStack(alignment: .leading, spacing: 5) {
                        Image(systemName: VizoStyle.symbol(store.groupName(name))).font(.system(size: 18, weight: .medium)).foregroundStyle(.white.opacity(0.85))
                        Spacer(minLength: 0)
                        Text(store.groupName(name)).font(Onest.title3B).foregroundStyle(.white).lineLimit(2).minimumScaleFactor(0.6).multilineTextAlignment(.leading)
                        Text(store.t("channels_count", String(store.index.groups[name]?.count ?? 0))).font(Onest.caption).foregroundStyle(.white.opacity(0.75))
                    }
                    .padding(14).frame(maxWidth: .infinity, minHeight: 112, alignment: .leading)
                    .background(LinearGradient(colors: [Theme.c(Self.tints[place % Self.tints.count]), Theme.c(Self.tints[place % Self.tints.count]).opacity(0.45)], startPoint: .topLeading, endPoint: .bottomTrailing), in: RoundedRectangle(cornerRadius: 20, style: .continuous))
                }.buttonStyle(.plain).accessibilityIdentifier("home-category")
            }
        }
    }
}
