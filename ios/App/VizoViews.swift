// Copyright (C) 2026 YAi. All rights reserved.
import SwiftUI

enum VizoStyle {
    static var mint: Color { Theme.accent }
    static var cyan: Color { Theme.accent }
    static var chip: LinearGradient { LinearGradient(colors: [cyan.opacity(0.36), cyan.opacity(0.13)], startPoint: .topLeading, endPoint: .bottomTrailing) }
    static let views = [("tile", "shell_view_tile"), ("list", "shell_view_list"), ("grid", "shell_view_grid"), ("poster", "shell_view_poster")]

    static func symbol(_ title: String) -> String {
        let t = title.lowercased()
        func has(_ words: String...) -> Bool { words.contains { t.contains($0) } }
        if has("кино", "кіно", "фильм", "фільм", "movie", "film", "cinema", "kino") { return "film" }
        if has("спорт", "sport", "футбол", "football") { return "soccerball" }
        if has("музык", "музик", "music", "musik") { return "music.note" }
        if has("детск", "дитяч", "мульт", "kids", "child", "kinder") { return "face.smiling" }
        if has("новост", "новин", "информац", "інформац", "news", "nachricht") { return "newspaper" }
        if has("сериал", "серіал", "series", "serien") { return "play.rectangle.on.rectangle" }
        return "folder"
    }
}

typealias VizoBackground = CanvasBackground

struct VizoMark: View {
    var size: CGFloat = 34
    var body: some View {
        Image(systemName: "play.fill").font(.system(size: size * 0.38)).foregroundStyle(VizoStyle.mint)
            .frame(width: size, height: size)
            .background(VizoStyle.chip, in: RoundedRectangle(cornerRadius: size * 0.35, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: size * 0.35, style: .continuous).stroke(VizoStyle.cyan.opacity(0.7), lineWidth: 1))
            .accessibilityHidden(true)
    }
}

enum VizoRoute: Hashable {
    case category(String), menu, settings, guide, search, movies, series, sport, local, remote, playlists, profile, multi
}

/// VIZO: главная — это категории, остальное открывается поверх. Нижней панели нет, как на Android.
struct VizoShell: View {
    @EnvironmentObject var store: AppStore
    @State private var path: [VizoRoute] = []

    var body: some View {
        NavigationStack(path: $path) {
            VizoHome(open: { path.append($0) })
                .navigationDestination(for: VizoRoute.self) { route in
                    screen(route).environmentObject(store)
                }
        }
        .tint(VizoStyle.cyan)
        .onAppear { if UserDefaults.standard.bool(forKey: "startLive") { path = [.category(ChannelLists.all)] } }
        .onChange(of: store.requestedTab) { requested in
            guard let requested else { return }
            store.requestedTab = nil
            switch requested {
            case "live": path = [.category(ChannelLists.all)]
            case "guide": path = [.guide]
            case "movies": path = [.movies]
            case "series": path = [.series]
            default: path = []
            }
        }
    }

    @ViewBuilder private func screen(_ route: VizoRoute) -> some View {
        switch route {
        case .category(let id): VizoChannels(category: id, openGuide: { path.append(.guide) })
        case .menu: VizoMenu(open: { path.append($0) })
        case .settings: VizoSettings(open: { path.append($0) })
        case .guide: GuideView().navigationBarTitleDisplayMode(.inline)
        case .search: SearchView()
        case .movies: LibraryView(series: false)
        case .series: LibraryView(series: true)
        case .sport: SportView()
        case .local: LocalFilesView()
        case .remote: RemoteView()
        case .playlists: SourcesView()
        case .profile: ProfileHub()
        case .multi: MultiScreen()
        }
    }
}

struct VizoHome: View {
    @EnvironmentObject var store: AppStore
    @Environment(\.horizontalSizeClass) private var width
    let open: (VizoRoute) -> Void
    @AppStorage("vizoCategoryList") private var asList = false
    @AppStorage("vizoBorder") private var frames = true
    @State private var look = false
    @State private var adding = false
    @State private var locked: String?
    @State private var pin = ""

    private struct Entry: Identifiable { let id: String; let title: String; let symbol: String; let count: Int; let route: VizoRoute; let group: Bool }

    private var entries: [Entry] {
        let index = store.index
        var list = [
            Entry(id: "all", title: store.t("vizo_all"), symbol: "tv", count: index.channels.count, route: .category(ChannelLists.all), group: false),
            Entry(id: "recent", title: store.t("vizo_history"), symbol: "clock", count: store.recentChannels.count, route: .category(ChannelLists.recent), group: false),
            Entry(id: "favorites", title: store.t("vizo_favorites"), symbol: "heart.fill", count: index.favorites.count, route: .category(ChannelLists.favorites), group: false),
            Entry(id: "archive", title: store.t("vizo_archive"), symbol: "clock.arrow.circlepath", count: index.archived.count, route: .category(ChannelLists.archive), group: false),
        ]
        if !index.films.isEmpty { list.append(Entry(id: "movies", title: store.t("vizo_movies"), symbol: "film", count: index.films.count, route: .movies, group: false)) }
        if !index.shows.isEmpty { list.append(Entry(id: "series", title: store.t("vizo_series"), symbol: "play.rectangle.on.rectangle", count: index.shows.count, route: .series, group: false)) }
        list += index.names.map { name in
            let closed = store.hasPin && store.lockedGroups.contains(name) && !store.unlockedGroups.contains(name)
            return Entry(id: "group/" + name, title: store.groupName(name), symbol: closed ? "lock.fill" : VizoStyle.symbol(store.groupName(name)),
                         count: index.groups[name]?.count ?? 0, route: .category(name), group: true)
        }
        return list
    }

    var body: some View {
        VStack(spacing: 10) {
            header
            if store.activeSource != nil { tools }
            if store.activeSource == nil { empty }
            else if !store.catalogReady { Spacer(); ProgressView(); Spacer() }
            else { categories }
        }
        .padding(.horizontal, 16).padding(.top, 6)
        .background(FogBackground())
        .toolbar(.hidden, for: .navigationBar)
        .sheet(isPresented: $look) { LookSheet() }
        .fullScreenCover(isPresented: $adding, onDismiss: { store.clearVerification() }) {
            SourceEditor(source: .blank(profile: store.currentProfile?.id ?? "guest")) { adding = false }.environmentObject(store)
        }
        .alert(store.t("pin"), isPresented: Binding(get: { locked != nil }, set: { if !$0 { locked = nil } })) {
            SecureField(store.t("pin"), text: $pin)
            Button(store.t("check")) {
                if let name = locked {
                    if store.parentalMatches(pin) { store.unlockedGroups.insert(name); open(.category(name)) } else { store.errorText = store.t("pinRejected") }
                }
                pin = ""
                locked = nil
            }
            Button(store.t("cancel"), role: .cancel) { pin = ""; locked = nil }
        }
    }

    private var header: some View {
        HStack(spacing: 8) {
            VizoMark()
            Text("VIZO").font(Onest.title2B).foregroundStyle(store.palette.text)
            Spacer(minLength: 0)
            icon("magnifyingglass", "vizo_search", "vizo-search") { open(.search) }
            icon("calendar", "vizo_guide", "vizo-guide") { open(.guide) }
            icon("line.3.horizontal", "vizo_menu", "vizo-menu") { open(.menu) }
            icon("slider.horizontal.3", "vizo_settings", "vizo-settings") { open(.settings) }
        }
    }

    private var tools: some View {
        HStack(spacing: 8) {
            Group {
                if store.loading { Text(store.t("vizo_refreshing")) }
                else if store.guideLoading { Text(store.t("library_stage_guide")) }
                else if let time = store.activeSource?.updatedAt { Text(store.t("updated_at", Date(timeIntervalSince1970: time).shown(date: .numeric, time: .shortened))) }
            }
            .font(Onest.footnote).foregroundStyle(store.palette.secondary).lineLimit(1).minimumScaleFactor(0.8).accessibilityIdentifier("vizo-updated")
            Spacer(minLength: 0)
            icon("arrow.triangle.2.circlepath", "vizo_sync", "vizo-refresh") { Task { await store.refreshActive() } }.disabled(store.loading)
            icon("paintpalette", "shell_appearance", "vizo-theme") { look = true }
        }
    }

    private func icon(_ symbol: String, _ label: String, _ id: String, action: @escaping () -> Void) -> some View {
        Button(action: action) { GlassIcon(symbol: symbol) }.buttonStyle(.plain).hoverEffect(.lift)
            .accessibilityLabel(store.t(label)).accessibilityIdentifier(id)
    }

    private var empty: some View {
        VStack(spacing: 18) {
            Spacer()
            VizoMark(size: 76)
            Text(store.t("vizo_empty")).font(Onest.title3).foregroundStyle(store.palette.text).multilineTextAlignment(.center)
            Button { adding = true } label: {
                Label(store.t("hub_add"), systemImage: "plus").font(Onest.headline).foregroundStyle(Theme.onAccent)
                    .padding(.horizontal, 24).frame(minHeight: 50).background(spectrum, in: Capsule())
            }.buttonStyle(.plain).accessibilityIdentifier("vizo-add")
            Button(store.t("demo")) { Task { await store.loadDemo() } }
                .font(Onest.subheadline).foregroundStyle(store.palette.secondary).disabled(store.loading).accessibilityIdentifier("load-demo")
            if store.loading { ProgressView() }
            Spacer()
        }.frame(maxWidth: 420)
    }

    private var categories: some View {
        let columns = asList ? [GridItem(.flexible())]
            : width == .regular ? [GridItem(.adaptive(minimum: 190), spacing: 14)] : [GridItem(.flexible(), spacing: 14), GridItem(.flexible(), spacing: 14)]
        return ScrollView {
            LazyVGrid(columns: columns, spacing: asList ? 8 : 14) {
                ForEach(entries) { entry in
                    Button { choose(entry) } label: {
                        if asList { GlassRow(symbol: entry.symbol, title: entry.title, value: String(entry.count)) } else { tile(entry) }
                    }
                    .buttonStyle(.plain).hoverEffect(.highlight)
                    .accessibilityElement(children: .ignore)
                    .accessibilityLabel(entry.title + ", " + String(entry.count)).accessibilityAddTraits(.isButton)
                    .accessibilityIdentifier(entry.group ? "vizo-group" : "vizo-" + entry.id)
                    .contextMenu { if entry.group { groupMenu(String(entry.id.dropFirst(6))) } }
                }
            }.padding(.vertical, 8).padding(.bottom, 20)
        }.scrollIndicators(.hidden)
    }

    private func choose(_ entry: Entry) {
        if entry.group, entry.symbol == "lock.fill" { locked = String(entry.id.dropFirst(6)) } else { open(entry.route) }
    }

    @ViewBuilder private func groupMenu(_ name: String) -> some View {
        Button { store.hiddenGroups.append(name); store.save() } label: { Label(store.t("vizo_hide_category"), systemImage: "eye.slash") }
        if store.hasPin && !store.lockedGroups.contains(name) {
            Button { store.lockedGroups.append(name); store.save() } label: { Label(store.t("vizo_lock"), systemImage: "lock") }
        }
    }

    private func tile(_ entry: Entry) -> some View {
        VStack(alignment: .leading) {
            HStack {
                Image(systemName: entry.symbol).font(.system(size: 16, weight: .medium)).foregroundStyle(VizoStyle.mint)
                    .frame(width: 34, height: 34).background(VizoStyle.chip, in: RoundedRectangle(cornerRadius: 11, style: .continuous))
                Spacer()
                Text(String(entry.count)).font(Onest.subheadlineB).foregroundStyle(store.palette.secondary)
            }
            Spacer(minLength: 8)
            Text(entry.title).font(Onest.headline).foregroundStyle(store.palette.text).lineLimit(entry.title.contains(" ") ? 2 : 1).multilineTextAlignment(.leading).minimumScaleFactor(0.5)
        }
        .padding(.horizontal, 14).padding(.vertical, 12)
        .frame(maxWidth: .infinity, minHeight: 112, alignment: .leading)
        .modifier(VizoGlass(frame: frames))
    }
}

struct VizoGlass: ViewModifier {
    var frame = true
    var selected = false
    @Environment(\.colorScheme) private var scheme
    func body(content: Content) -> some View {
        let shape = RoundedRectangle(cornerRadius: 20, style: .continuous)
        let top = scheme == .dark ? Color.white.opacity(selected ? 0.26 : 0.17) : Color.white.opacity(0.92)
        let bottom = scheme == .dark ? Color.white.opacity(0.055) : Color.white.opacity(0.6)
        content
            .background(shape.fill(LinearGradient(colors: [top, bottom], startPoint: .top, endPoint: .bottom)))
            .overlay(shape.stroke(selected ? VizoStyle.cyan : Color.white.opacity(frame ? 0.20 : 0), lineWidth: selected ? 2 : 1))
            .contentShape(shape)
    }
}

/// Меню VIZO: фильмы, спорт, пульт и остальные разделы.
struct VizoMenu: View {
    @EnvironmentObject var store: AppStore
    @AppStorage("showSport") private var showSport = false
    let open: (VizoRoute) -> Void

    var body: some View {
        VizoList(title: "vizo_menu") {
            if let last = store.recentChannels.first {
                Button { store.openChannel(last, from: store.recentChannels) } label: { GlassRow(symbol: "play.fill", title: store.t("vizo_continue"), value: last.name) }.accessibilityIdentifier("menu-continue")
            }
            row("heart", "vizo_favorites", .category(ChannelLists.favorites))
            if !store.index.films.isEmpty { row("film", "vizo_movies", .movies) }
            if !store.index.shows.isEmpty { row("play.rectangle.on.rectangle", "vizo_series", .series) }
            row("calendar", "vizo_guide", .guide)
            if showSport { row("soccerball", "vizo_sport", .sport) }
            row("square.grid.2x2", "multi", .multi)
            row("arrow.down.circle", "vizo_downloads", .local)
            row("appletvremote.gen1", "vizo_remote", .remote)
            Button { Task { await store.refreshActive() } } label: { GlassRow(symbol: "arrow.triangle.2.circlepath", title: store.t("vizo_sync"), value: store.loading ? "…" : nil) }
                .disabled(store.loading || store.activeSource == nil)
        }
    }

    private func row(_ symbol: String, _ title: String, _ route: VizoRoute) -> some View {
        Button { open(route) } label: { GlassRow(symbol: symbol, title: store.t(title)) }.accessibilityIdentifier("menu-" + title)
    }
}

/// Быстрые настройки VIZO: справа видно, что включено; нажатие меняет сразу.
struct VizoSettings: View {
    @EnvironmentObject var store: AppStore
    let open: (VizoRoute) -> Void
    @AppStorage("vizoCategoryList") private var asList = false
    @AppStorage("vizoView") private var view = "tile"
    @AppStorage("vizoBorder") private var frames = true
    @State private var look = false
    @State private var account = false
    @AppStorage("fog") private var fog = false

    var body: some View {
        VizoList(title: "vizo_settings") {
            Button { look = true } label: { GlassRow(symbol: "paintpalette", title: store.t("shell_appearance"), value: store.t("look_" + store.shell)) }.accessibilityIdentifier("vizo-look")
            Button { asList.toggle() } label: { GlassRow(symbol: asList ? "list.bullet" : "square.grid.2x2", title: store.t("shell_categories_view"), value: store.t(asList ? "shell_view_list" : "shell_view_tile")) }
                .accessibilityIdentifier("vizo-category-view")
            Button { view = VizoChannels.next(view) } label: { GlassRow(symbol: view == "list" ? "list.bullet" : "square.grid.2x2", title: store.t("shell_channels_view"), value: store.t(VizoChannels.title(view))) }
                .accessibilityIdentifier("vizo-channel-view")
            Button { frames.toggle() } label: { GlassRow(symbol: "square.dashed", title: store.t("shell_frames"), value: store.t(frames ? "shell_on" : "shell_off")) }
                .accessibilityIdentifier("vizo-frames")
            Button { open(.playlists) } label: { GlassRow(symbol: "square.stack", title: store.t("vizo_playlists"), value: store.activeSource?.name) }.accessibilityIdentifier("vizo-playlists")
            Button { account = true } label: { GlassRow(symbol: "person.crop.circle", title: store.t(store.account.session == nil ? "acc_title" : "acc_yours"), value: store.account.session?.login) }.accessibilityIdentifier("vizo-account")
            Button { fog.toggle() } label: { GlassRow(symbol: "cloud.fog", title: store.t("vizo_fog"), value: store.t(fog ? "shell_on" : "shell_off")) }.accessibilityIdentifier("vizo-fog")
            Button { open(.profile) } label: { GlassRow(symbol: "person", title: store.t("profile_own"), value: store.currentProfile.map(store.profileLabel)) }.accessibilityIdentifier("vizo-profile")
            Button { store.showSettings = true } label: { GlassRow(symbol: "gearshape", title: store.t("vizo_full_settings")) }.accessibilityIdentifier("vizo-all-settings")
        }
        .sheet(isPresented: $look) { LookSheet() }
        .sheet(isPresented: $account) {
            NavigationStack { if store.account.session == nil { SignInView() } else { AccountView() } }.environmentObject(store).environmentObject(store.account)
        }
    }
}

/// Последний канал за списком: размыт, приглушён и без звука.
struct FogBackground: View {
    @EnvironmentObject var store: AppStore
    @AppStorage("fog") private var fog = false
    var body: some View {
        ZStack {
            CanvasBackground()
            if fog, let channel = store.recentChannels.first, store.canPreview(channel), !store.showSettings {
                PlayerLayerSurface(player: store.previewPlayer, gravity: .resizeAspectFill) { _ in }
                    .blur(radius: 46).opacity(0.42).ignoresSafeArea().allowsHitTesting(false).accessibilityHidden(true)
                    .task(id: channel.id) { store.startPreview(channel) }
                    .onDisappear { store.pausePreview() }
            }
        }
    }
}

private struct VizoList<Content: View>: View {
    @EnvironmentObject var store: AppStore
    let title: String
    @ViewBuilder let content: () -> Content
    var body: some View {
        ScrollView {
            VStack(spacing: 9) { content() }.buttonStyle(.plain).padding(16).frame(maxWidth: 640).frame(maxWidth: .infinity)
        }
        .background(VizoBackground())
        .navigationTitle(store.t(title)).navigationBarTitleDisplayMode(.inline)
    }
}

/// Каналы категории. Избранное — по категориям, плеер листает всё, что на экране.
struct VizoChannels: View {
    @EnvironmentObject var store: AppStore
    @Environment(\.dismiss) private var dismiss
    @Environment(\.horizontalSizeClass) private var width
    let category: String
    let openGuide: () -> Void
    @AppStorage("vizoView") private var view = "tile"
    @AppStorage("vizoBorder") private var frames = true
    @AppStorage("channelOrder") private var order = "default"
    @AppStorage("favoriteRows") private var favoriteRows = false
    @State private var query = ""
    @State private var searching = false
    @State private var archiveOnly = false
    @State private var channels: [ChannelItem] = []
    @State private var ready = false
    @State private var sorting = false
    @State private var schedule: ChannelItem?
    @State private var pointed: String?

    static func title(_ view: String) -> String { VizoStyle.views.first { $0.0 == view }?.1 ?? "shell_view_tile" }
    static func next(_ view: String) -> String {
        let place = VizoStyle.views.firstIndex { $0.0 == view } ?? 0
        return VizoStyle.views[(place + 1) % VizoStyle.views.count].0
    }

    private var name: String {
        switch category {
        case ChannelLists.all: return store.t("vizo_all")
        case ChannelLists.favorites:
            // На широком экране ряды одинаковые, поэтому категорию пишем в заголовке.
            guard width == .regular, let current = channels.first(where: { $0.id == (pointed ?? store.recent.first) }) ?? channels.first else { return store.t("vizo_favorites") }
            return store.t("vizo_favorites") + " · " + store.groupName(current.group)
        case ChannelLists.recent: return store.t("vizo_history")
        case ChannelLists.archive: return store.t("vizo_archive")
        default: return store.groupName(category)
        }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 10) {
                Button { dismiss() } label: { GlassIcon(symbol: "arrow.left") }.buttonStyle(.plain).accessibilityLabel(store.t("vizo_back")).accessibilityIdentifier("vizo-back")
                Text(name).font(Onest.title2B).foregroundStyle(store.palette.text).lineLimit(1).minimumScaleFactor(0.7).accessibilityIdentifier("vizo-title")
                Text(String(channels.count)).font(Onest.headline).foregroundStyle(VizoStyle.cyan).accessibilityIdentifier("vizo-count")
                Spacer(minLength: 0)
            }.padding(.horizontal, 16)
            actions
            if searching {
                TextField(store.t("search"), text: $query).font(Onest.body).padding(13).glass(18).padding(.horizontal, 16).accessibilityIdentifier("live-search")
            }
            if ready && channels.isEmpty {
                Text(store.t(archiveOnly ? "vizo_no_archive" : category == ChannelLists.favorites ? "favorites_hint" : "vizo_no_channels")).font(Onest.body).foregroundStyle(store.palette.secondary).padding(.horizontal, 20)
                Spacer()
            } else if category == ChannelLists.favorites && !favoriteRows {
                ScrollView {
                    FavoriteTiles(channels: channels) { store.openChannel($0, from: channels) }.padding(.horizontal, 16).padding(.vertical, 8).padding(.bottom, 20)
                }
            } else { list }
        }
        .padding(.top, 6)
        .background(FogBackground())
        .backSwipe { dismiss() }
        .toolbar(.hidden, for: .navigationBar)
        .task(id: [store.index.identity.uuidString, query, order, String(archiveOnly), category == ChannelLists.recent || order == "frequency" ? store.recent.first ?? "" : ""]) { await load() }
        .confirmationDialog(store.t("look_sort_title"), isPresented: $sorting, titleVisibility: .visible) {
            ForEach(ChannelLists.orders, id: \.0) { item in Button((order == item.0 ? "✓ " : "") + store.t(item.1)) { order = item.0 } }
        }
        .fullScreenCover(item: $schedule) { channel in NavigationStack { StationSchedule(channel: channel) }.environmentObject(store) }
    }

    private var actions: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                action("magnifyingglass", "vizo_search", "search", searching) { searching.toggle(); if !searching { query = "" } }
                action("line.3.horizontal.decrease", "vizo_order", "order") { sorting = true }
                if category == ChannelLists.favorites { FavoriteViewButton() }
                Button { view = Self.next(view) } label: { chip("square.grid.2x2", store.t("vizo_view", store.t(Self.title(view))), false) }.accessibilityIdentifier("vizo-view")
                action("clock.arrow.circlepath", "vizo_only_archive", "archive-only", archiveOnly) { archiveOnly.toggle() }
                action("calendar", "vizo_guide", "guide") { openGuide() }
                action("arrow.triangle.2.circlepath", "refresh", "sync") { Task { await store.refreshActive() } }.disabled(store.loading)
            }.buttonStyle(.plain).padding(.horizontal, 16)
        }.fixedSize(horizontal: false, vertical: true)
    }

    private func action(_ symbol: String, _ title: String, _ id: String, _ active: Bool = false, run: @escaping () -> Void) -> some View {
        Button(action: run) { chip(symbol, store.t(title), active) }.accessibilityIdentifier("vizo-" + id).accessibilityAddTraits(active ? .isSelected : [])
    }

    private func chip(_ symbol: String, _ title: String, _ active: Bool) -> some View {
        HStack(spacing: 9) {
            Image(systemName: symbol).font(.system(size: 15, weight: .medium)).foregroundStyle(VizoStyle.cyan)
            Text(title).font(Onest.subheadlineB).foregroundStyle(active ? Theme.accent : store.palette.text)
        }
        .padding(.horizontal, 15).frame(height: 44)
        .background { if active { RoundedRectangle(cornerRadius: 18, style: .continuous).fill(Theme.accent.opacity(0.26)) } }
        .glass(18)
    }

    private var list: some View {
        let parts = ChannelLists.parts(channels, category: width == .regular ? "" : category, order: order)
        let wide = width == .regular
        let minimum: CGFloat = ["list": 600, "grid": 130, "poster": 190][view] ?? 210
        let count = ["list": 1, "grid": 3][view] ?? 2
        let columns = wide ? (view == "list" ? [GridItem(.flexible())] : [GridItem(.adaptive(minimum: minimum), spacing: 14)])
            : Array(repeating: GridItem(.flexible(), spacing: view == "grid" ? 9 : 14), count: count)
        return ScrollViewReader { proxy in
            ScrollView {
                LazyVGrid(columns: columns, alignment: .leading, spacing: view == "list" ? 8 : 14) {
                    ForEach(parts) { part in
                        Section {
                            ForEach(part.items) { channel in card(channel) }
                        } header: {
                            if !part.name.isEmpty {
                                Text(store.groupName(part.name)).font(Onest.headline).foregroundStyle(VizoStyle.cyan)
                                    .frame(maxWidth: .infinity, alignment: .leading).padding(.leading, 4).padding(.top, 6)
                                    .accessibilityAddTraits(.isHeader).accessibilityIdentifier("favorite-heading")
                            }
                        }
                    }
                }.padding(.horizontal, 16).padding(.vertical, 8).padding(.bottom, 20)
            }
            .scrollDismissesKeyboard(.immediately)
            .onChange(of: store.returned) { _ in center(proxy) }
            .onChange(of: ready) { _ in center(proxy) }
        }
    }

    /// Список стоит на последнем просмотренном канале.
    private func center(_ proxy: ScrollViewProxy) {
        guard query.isEmpty, let last = store.recent.first, channels.contains(where: { $0.id == last }) else { return }
        DispatchQueue.main.async { proxy.scrollTo(last, anchor: .center) }
    }

    private func card(_ channel: ChannelItem) -> some View {
        Button { store.openChannel(channel, from: channels) } label: { VizoCard(channel: channel, view: view, frame: frames, selected: store.recent.first == channel.id) }
            .buttonStyle(.plain).hoverEffect(.highlight).id(channel.id)
            .onHover { if $0 { pointed = channel.id } }
            .accessibilityIdentifier("live-" + channel.id)
            .contextMenu {
                Button { store.toggleFavorite(channel) } label: { Label(store.t("favorites"), systemImage: channel.favorite ? "heart.slash" : "heart") }
                Button { schedule = channel } label: { Label(store.t("program"), systemImage: "calendar") }
                Button { store.setProtection(channel, hidden: true, locked: channel.locked) } label: { Label(store.t("look_hide_channel"), systemImage: "eye.slash") }
            }
    }

    private func load() async {
        if !query.isEmpty { try? await Task.sleep(nanoseconds: 160_000_000) }
        guard !Task.isCancelled else { return }
        let index = store.index, recent = store.recent, category = category, query = query, order = order, archiveOnly = archiveOnly
        let found = await Task.detached(priority: .userInitiated) {
            ChannelLists.list(index, category: category, query: query, order: order, recent: recent, archiveOnly: archiveOnly)
        }.value
        guard !Task.isCancelled else { return }
        channels = found
        if store.catalogReady { ready = true }
    }
}

struct VizoCard: View {
    @EnvironmentObject var store: AppStore
    let channel: ChannelItem
    let view: String
    let frame: Bool
    let selected: Bool

    private var logo: some View {
        ChannelLogo(channel: channel, width: view == "poster" ? 96 : 54, height: view == "poster" ? 72 : 42)
    }

    private var heart: some View {
        Group { if channel.favorite { Image(systemName: "heart.fill").font(.system(size: 13)).foregroundStyle(VizoStyle.mint) } }
    }

    var body: some View {
        Group {
            switch view {
            case "list":
                HStack(spacing: 12) {
                    logo
                    VStack(alignment: .leading, spacing: 3) { title(1); airing(1) }
                    Spacer(minLength: 0)
                    if channel.catchup { Image(systemName: "clock.arrow.circlepath").font(.system(size: 13)).foregroundStyle(store.palette.secondary) }
                    heart
                }.padding(.horizontal, 12).frame(maxWidth: .infinity, minHeight: 66)
            case "grid", "poster":
                VStack(spacing: 7) {
                    logo
                    title(2).multilineTextAlignment(.center)
                    airing(1)
                }.padding(9).frame(maxWidth: .infinity, minHeight: view == "poster" ? 186 : 138)
                    .overlay(alignment: .topTrailing) { heart.padding(9) }
            default:
                VStack(alignment: .leading, spacing: 8) {
                    HStack(spacing: 10) { logo; title(2); Spacer(minLength: 0); heart }
                    Spacer(minLength: 0)
                    airing(2)
                }.padding(12).frame(maxWidth: .infinity, minHeight: 122, alignment: .leading)
            }
        }
        .modifier(VizoGlass(frame: frame, selected: selected))
        .accessibilityElement(children: .combine)
    }

    private func title(_ lines: Int) -> some View {
        Text(channel.name).font(view == "grid" ? Onest.caption : Onest.subheadline).foregroundStyle(store.palette.text).lineLimit(lines)
    }

    private func airing(_ lines: Int) -> some View {
        TimelineView(.periodic(from: Date(timeIntervalSinceReferenceDate: 0), by: 60)) { time in
            if let now = store.currentProgramme(channel.id) {
                VStack(alignment: .leading, spacing: 5) {
                    Text(now.title).font(Onest.caption).foregroundStyle(VizoStyle.mint).lineLimit(lines).multilineTextAlignment(.leading)
                        .frame(maxWidth: .infinity, alignment: view == "grid" || view == "poster" ? .center : .leading)
                    ProgressView(value: min(1, max(0, (time.date.timeIntervalSince1970 - now.start) / max(1, now.stop - now.start)))).tint(VizoStyle.cyan)
                }
            }
        }
    }
}

struct ChannelLogo: View {
    let channel: ChannelItem
    var width: CGFloat = 44
    var height: CGFloat = 44
    var body: some View {
        AsyncImage(url: URL(string: channel.logo)) { image in image.resizable().scaledToFit().padding(3) } placeholder: {
            Text(initials).font(Onest.size(width > 70 ? 20 : 13, .medium)).foregroundStyle(Color(red: 0.72, green: 0.82, blue: 0.79))
        }
        .frame(width: width, height: height)
        .background(Color(red: 0.11, green: 0.17, blue: 0.16), in: RoundedRectangle(cornerRadius: 11, style: .continuous))
        .accessibilityHidden(true)
    }

    private var initials: String {
        let words = channel.name.split(separator: " ")
        return words.prefix(2).compactMap { $0.first.map(String.init) }.joined().uppercased()
    }
}

/// Окно выбора темы.
struct LookSheet: View {
    @EnvironmentObject var store: AppStore
    @Environment(\.dismiss) private var dismiss
    var body: some View {
        VStack(spacing: 18) {
            Text(store.t("shell_appearance")).font(Onest.title3)
            LookSelector()
            ThemeSwatches()
            Button(store.t("look_close")) { dismiss() }.buttonStyle(GlassChip()).accessibilityIdentifier("look-close")
        }
        .foregroundStyle(store.palette.text).padding(20)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(CanvasBackground())
        .presentationDetents([.medium, .large])
    }
}
