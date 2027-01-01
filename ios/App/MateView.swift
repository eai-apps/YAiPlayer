// Copyright (C) 2026 YAi. All rights reserved.
import SwiftUI

/// Mate — тема для iPad в горизонтали: меню, категории, каналы и карточка передачи рядом, одним экраном.
struct MateShell: View {
    @EnvironmentObject var store: AppStore
    @AppStorage("showSport") private var showSport = false
    @AppStorage("favoriteRows") private var favoriteRows = false
    @State private var level = "categories"
    @State private var category = ChannelLists.all
    @State private var channels: [ChannelItem] = []
    @State private var chosen: String?
    @State private var page: VizoRoute?
    @State private var look = false
    @State private var adding = false
    @State private var closed: String?
    @State private var pin = ""

    private var channel: ChannelItem? { chosen.flatMap { store.index.byID[$0] } ?? channels.first }

    var body: some View {
        #if DEBUG
        let _ = { Stalls.draws += 1 }()
        #endif
        HStack(alignment: .top, spacing: 16) {
            if level == "menu" { menu.frame(width: 250).transition(.move(edge: .leading).combined(with: .opacity)) }
            else if level == "settings" { quick.frame(width: 320).transition(.move(edge: .leading).combined(with: .opacity)) }
            else { rail }
            if store.activeSource == nil { empty } else {
                if level != "channels" { categories.frame(width: 240) }
                list.frame(minWidth: 250, idealWidth: 340, maxWidth: level == "channels" ? 420 : 360)
                NowPane(channel: channel, refresh: { Task { await store.refreshActive() } }, guide: { page = .guide }).frame(maxWidth: .infinity)
            }
        }
        .padding(14)
        .foregroundStyle(store.palette.text)
        .background(CanvasBackground())
        .backSwipe { level = "categories" }
        .animation(.easeInOut(duration: 0.34), value: level)
        .fullScreenCover(isPresented: Binding(get: { page != nil }, set: { if !$0 { page = nil } })) { covered }
        .sheet(isPresented: $look) { LookSheet().environmentObject(store) }
        .fullScreenCover(isPresented: $adding, onDismiss: { store.clearVerification() }) {
            SourceEditor(source: .blank(profile: store.currentProfile?.id ?? "guest")) { adding = false }.environmentObject(store)
        }
        .onChange(of: store.playing) { if $0 != nil { page = nil } }
        .onChange(of: store.playingMovie) { if $0 != nil { page = nil } }
        .onChange(of: store.returned) { _ in chosen = store.recent.first ?? chosen }
        .task(id: [store.index.identity.uuidString, category, category == ChannelLists.recent ? store.recent.first ?? "" : ""]) {
            let index = store.index, category = category, recent = store.recent
            let found = await Task.detached(priority: .userInitiated) { ChannelLists.list(index, category: category, recent: recent) }.value
            guard !Task.isCancelled else { return }
            channels = found
            if !found.contains(where: { $0.id == chosen }) { chosen = found.first { $0.id == recent.first }?.id ?? found.first?.id }
        }
        .alert(store.t("pin"), isPresented: Binding(get: { closed != nil }, set: { if !$0 { closed = nil } })) {
            SecureField(store.t("pin"), text: $pin)
            Button(store.t("check")) {
                if let name = closed { if store.parentalMatches(pin) { store.unlockedGroups.insert(name); category = name } else { store.errorText = store.t("pinRejected") } }
                pin = ""
                closed = nil
            }
            Button(store.t("cancel"), role: .cancel) { pin = ""; closed = nil }
        }
    }

    // MARK: Меню

    private var sections: [(String, String, VizoRoute?)] { [
        ("magnifyingglass", "vizo_search", .search), ("tv", "mate_channels", nil), ("calendar", "vizo_guide", .guide), ("film", "vizo_movies", .movies),
        ("play.rectangle.on.rectangle", "vizo_series", .series), ("soccerball", "vizo_sport", .sport), ("arrow.down.circle", "vizo_downloads", .local),
        ("square.stack", "vizo_playlists", .playlists), ("appletvremote.gen4", "vizo_remote", .remote), ("person", "profile_own", .profile),
    ].filter { showSport || $0.1 != "vizo_sport" } }

    private var rail: some View {
        VStack(spacing: 5) {
            Button { level = "menu" } label: { AppMark(size: 34) }.accessibilityLabel(store.t("vizo_menu")).accessibilityIdentifier("mate-menu").padding(.vertical, 6)
            ScrollView(showsIndicators: false) {
                VStack(spacing: 4) {
                    ForEach(sections, id: \.1) { item in
                        Button { open(item.2) } label: {
                            Image(systemName: item.0).font(.system(size: 18)).foregroundStyle(item.2 == nil ? store.palette.accent : store.palette.text).frame(width: 44, height: 44).contentShape(Rectangle())
                        }.accessibilityLabel(store.t(item.1)).accessibilityIdentifier("mate-" + item.1)
                    }
                }
            }
            Button { level = "settings" } label: { Image(systemName: "slider.horizontal.3").font(.system(size: 18)).frame(width: 44, height: 44) }.accessibilityLabel(store.t("vizo_settings")).accessibilityIdentifier("mate-settings")
        }.buttonStyle(.plain).padding(.vertical, 8).frame(width: 54).glass(27)
    }

    private func open(_ route: VizoRoute?) {
        level = "categories"
        if let route { store.pausePreview(); page = route }
    }

    private var menu: some View {
        ScrollView(showsIndicators: false) {
            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 12) {
                    AppMark(size: 42)
                    VStack(alignment: .leading) { Text("YAiPlayer Mate").font(Onest.headline); Text(AppInfo.version).font(Onest.caption).foregroundStyle(store.palette.accent) }
                }
                Text(store.currentProfile.map(store.profileLabel) ?? "").font(Onest.subheadlineB).padding(.top, 8)
                Text(store.activeSource?.name ?? store.t("w_no_playlist")).font(Onest.caption).foregroundStyle(store.palette.secondary).padding(.bottom, 10)
                ForEach(sections, id: \.1) { item in line(item.0, store.t(item.1), nil, item.2 == nil) { open(item.2) } }
                line("slider.horizontal.3", store.t("vizo_settings"), "›", false) { level = "settings" }
                line("rectangle.portrait.and.arrow.right", store.t("profileChange"), nil, false) { store.leaveProfile() }
            }.padding(14)
        }.glass(24)
    }

    private var quick: some View {
        ScrollView(showsIndicators: false) {
            VStack(alignment: .leading, spacing: 5) {
                Text(store.t("vizo_settings")).font(Onest.title3B).padding(.bottom, 8)
                line("paintpalette", store.t("shell_appearance"), "Mate", false) { look = true }
                line("list.bullet.rectangle", store.t("mate_hide_categories"), nil, false) { level = "channels" }
                line("square.stack", store.t("vizo_playlists"), store.activeSource?.name, false) { open(.playlists) }
                line("person", store.t("profile_own"), store.currentProfile.map(store.profileLabel), false) { open(.profile) }
                line("arrow.triangle.2.circlepath", store.t("vizo_sync"), store.loading ? "…" : nil, false) { Task { await store.refreshActive() } }
                line("gearshape", store.t("vizo_full_settings"), "›", false) { store.showSettings = true }
                line("chevron.left", store.t("vizo_back"), nil, false) { level = "categories" }
            }.padding(16)
        }.glass(24)
    }

    private func line(_ symbol: String, _ title: String, _ value: String?, _ active: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 12) {
                Image(systemName: symbol).font(.system(size: 17)).foregroundStyle(store.palette.accent).frame(width: 26)
                Text(title).font(Onest.subheadlineB).multilineTextAlignment(.leading).lineLimit(2)
                Spacer(minLength: 4)
                if let value { Text(value).font(Onest.caption).foregroundStyle(store.palette.secondary).lineLimit(1) }
            }.padding(.horizontal, 12).frame(minHeight: 44).contentShape(Rectangle())
                .background { if active { RoundedRectangle(cornerRadius: 15, style: .continuous).fill(store.palette.accent.opacity(0.24)) } }
        }.buttonStyle(.plain).hoverEffect(.highlight).accessibilityAddTraits(active ? .isSelected : [])
    }

    // MARK: Категории и каналы

    private var categories: some View {
        ScrollView(showsIndicators: false) {
            LazyVStack(alignment: .leading, spacing: 3) {
                line("square.stack", store.activeSource?.name ?? "", "›", false) { open(.playlists) }
                group("tv", store.t("vizo_all"), ChannelLists.all, store.index.channels.count)
                group("heart.fill", store.t("vizo_favorites"), ChannelLists.favorites, store.index.favorites.count)
                group("clock", store.t("vizo_history"), ChannelLists.recent, store.recentChannels.count)
                if !store.index.archived.isEmpty { group("clock.arrow.circlepath", store.t("vizo_archive"), ChannelLists.archive, store.index.archived.count) }
                if !store.index.films.isEmpty { line("film", store.t("vizo_movies"), "›", false) { open(.movies) } }
                if !store.index.shows.isEmpty { line("play.rectangle.on.rectangle", store.t("vizo_series"), "›", false) { open(.series) } }
                Text(store.t("mate_categories")).font(Onest.caption).foregroundStyle(store.palette.secondary).padding(.leading, 12).padding(.top, 10)
                ForEach(store.index.names, id: \.self) { name in
                    let locked = store.hasPin && store.lockedGroups.contains(name) && !store.unlockedGroups.contains(name)
                    line(locked ? "lock.fill" : VizoStyle.symbol(store.groupName(name)), store.groupName(name), String(store.index.groups[name]?.count ?? 0), category == name) {
                        if locked { closed = name } else { category = name }
                    }.accessibilityIdentifier("mate-group")
                }
            }
        }
    }

    private func group(_ symbol: String, _ title: String, _ id: String, _ count: Int) -> some View {
        line(symbol, title, String(count), category == id) { category = id }
    }

    private var list: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Button { level = level == "channels" ? "categories" : "channels" } label: { GlassIcon(symbol: level == "channels" ? "sidebar.left" : "chevron.left", size: 40) }.accessibilityLabel(store.t("mate_categories"))
                Text(title).font(Onest.headline).lineLimit(1)
                Text(String(channels.count)).font(Onest.subheadline).foregroundStyle(store.palette.accent)
                Spacer()
                if category == ChannelLists.favorites { FavoriteViewButton() }
                if store.loading || store.guideLoading { ProgressView() }
            }.buttonStyle(.plain)
            ScrollViewReader { proxy in
                ScrollView(showsIndicators: false) {
                    if channels.isEmpty && store.loading { LoadingChannels() }
                    if category == ChannelLists.favorites && !favoriteRows {
                        FavoriteTiles(channels: channels) { item in if channel?.id == item.id { store.openChannel(item, from: channels) } else { chosen = item.id } }.padding(.horizontal, 3)
                    } else { LazyVStack(spacing: 8) { ForEach(channels) { row($0) } }.padding(.vertical, 4).padding(.horizontal, 3) }
                }
                .onChange(of: store.returned) { _ in if let chosen { proxy.scrollTo(chosen, anchor: .center) } }
            }
            if store.catalogReady && !store.loading && channels.isEmpty { Text(store.t(category == ChannelLists.favorites ? "favorites_hint" : "vizo_no_channels")).font(Onest.subheadline).foregroundStyle(store.palette.secondary) }
        }
    }

    private var title: String {
        switch category {
        case ChannelLists.all: return store.t("vizo_all")
        case ChannelLists.favorites: return store.t("vizo_favorites")
        case ChannelLists.recent: return store.t("vizo_history")
        case ChannelLists.archive: return store.t("vizo_archive")
        default: return store.groupName(category)
        }
    }

    /// Первое нажатие показывает передачу и картинку, второе открывает канал на весь экран.
    private func row(_ item: ChannelItem) -> some View {
        let active = channel?.id == item.id
        return Button { if active { store.openChannel(item, from: channels) } else { chosen = item.id } } label: {
            HStack(spacing: 11) {
                ChannelLogo(channel: item, width: 48, height: 38)
                VStack(alignment: .leading, spacing: 4) {
                    Text(item.name).font(Onest.subheadlineB).lineLimit(1)
                    ProgrammeSummary(channel: item)
                }
                Spacer(minLength: 0)
                if item.favorite { Image(systemName: "heart.fill").font(.system(size: 12)).foregroundStyle(store.palette.accent) }
            }.padding(.horizontal, 12).frame(maxWidth: .infinity, minHeight: 60).background { if active { RoundedRectangle(cornerRadius: 18, style: .continuous).fill(store.palette.accent.opacity(0.24)) } }
                .glass(18).neon(active, 18).contentShape(Rectangle())
        }
        .buttonStyle(.plain).hoverEffect(.highlight).id(item.id).accessibilityIdentifier("live-" + item.id).accessibilityAddTraits(active ? .isSelected : [])
        .contextMenu { Button { store.toggleFavorite(item) } label: { Label(store.t("favorites"), systemImage: item.favorite ? "heart.slash" : "heart") } }
    }

    private var empty: some View {
        VStack(alignment: .leading, spacing: 14) {
            Text(store.t("vizo_add")).font(Onest.largeTitleB)
            Text(store.t("vizo_empty")).font(Onest.title3).foregroundStyle(store.palette.secondary)
            Button { adding = true } label: { Label(store.t("hub_add"), systemImage: "plus") }.buttonStyle(MainButton()).accessibilityIdentifier("mate-add")
            Button(store.t("demo")) { Task { await store.loadDemo() } }.buttonStyle(GlassChip()).disabled(store.loading).accessibilityIdentifier("load-demo")
            if store.loading { ProgressView() }
        }.frame(maxWidth: 520, maxHeight: .infinity).frame(maxWidth: .infinity)
    }

    private var covered: some View { MatePage(page: $page) }
}

/// Раздел Mate поверх главного экрана.
struct MatePage: View {
    @EnvironmentObject var store: AppStore
    @Binding var page: VizoRoute?
    var body: some View {
        NavigationStack {
            Group {
                switch page {
                case .guide: GuideView()
                case .search: SearchView()
                case .movies: LibraryView(series: false)
                case .series: LibraryView(series: true)
                case .sport: SportView()
                case .local: LocalFilesView()
                case .remote: RemoteView()
                case .playlists: SourcesView()
                case .profile: ProfileHub()
                default: EmptyView()
                }
            }.backSwipe { page = nil }.toolbar { ToolbarItem(placement: .navigationBarLeading) { Button { page = nil } label: { GlassIcon(symbol: "arrow.left", size: 38) }.accessibilityLabel(store.t("vizo_back")).accessibilityIdentifier("mate-back") } }
        }.environmentObject(store).environmentObject(store.account)
    }
}

/// Правая часть Mate: картинка канала, передача, кнопки и программа по дням.
struct NowPane: View {
    @EnvironmentObject var store: AppStore
    let channel: ChannelItem?
    let refresh: () -> Void
    let guide: () -> Void
    /// На телефоне программа дня открывается кнопкой, а не стоит под карточкой.
    var brief = false
    @Environment(\.verticalSizeClass) private var tall
    private var low: Bool { tall == .compact }
    @State private var schedule: ChannelItem?
    @State private var programme: [ProgrammeItem] = []

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            if let channel {
                // Картинка первой берёт всю ширину: иначе список под ней отбирает высоту и она ужимается.
                picture(channel).frame(maxWidth: .infinity).layoutPriority(2)
                card(channel).layoutPriority(1)
                HStack(spacing: 10) {
                    Button { store.openChannel(channel) } label: {
                        // Тесно (телефон боком) — только значок, а не буквы столбиком.
                        ViewThatFits(in: .horizontal) {
                            Label(store.t("watchNow"), systemImage: "play.fill").lineLimit(1).fixedSize().padding(.horizontal, 10)
                            Image(systemName: "play.fill")
                        }
                    }.buttonStyle(MainButton()).accessibilityLabel(store.t("watchNow")).accessibilityIdentifier("mate-watch")
                    round(channel.favorite ? "heart.fill" : "heart", "favorites") { store.toggleFavorite(channel) }
                    round("calendar", "program") { schedule = channel }
                    round("arrow.triangle.2.circlepath", "vizo_sync", run: refresh)
                }
                if !brief { ScrollView(showsIndicators: false) { LazyVStack(spacing: 4) { ForEach(programme) { line($0, channel) } } } }
            } else if !brief { Spacer() }
        }
        .task(id: [channel?.id ?? "", store.guideRevision.uuidString]) {
            guard let channel, !brief else { programme = []; return }
            let now = Date().timeIntervalSince1970
            programme = await store.schedule(channel).filter { $0.stop > now - (channel.catchup ? 86_400 : 0) }
        }
        .fullScreenCover(item: $schedule) { item in NavigationStack { StationSchedule(channel: item) }.environmentObject(store) }
    }

    private func picture(_ channel: ChannelItem) -> some View {
        Button { store.openChannel(channel) } label: {
            ZStack {
                Color.black
                if store.canPreview(channel) {
                    PlayerLayerSurface(player: store.previewPlayer, gravity: .resizeAspect) { _ in }.allowsHitTesting(false)
                        .task(id: channel.id) { try? await Task.sleep(nanoseconds: 350_000_000); if !Task.isCancelled { store.startPreview(channel) } }
                        .onDisappear { store.pausePreview() }
                } else { ChannelLogo(channel: channel, width: 120, height: 90) }
            }.aspectRatio(16 / 9, contentMode: .fit).clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
        }.buttonStyle(.plain).accessibilityLabel(channel.name).accessibilityIdentifier("mate-picture")
    }

    private func card(_ channel: ChannelItem) -> some View {
        TimelineView(.periodic(from: Date(timeIntervalSinceReferenceDate: 0), by: 30)) { time in
            VStack(alignment: .leading, spacing: 7) {
                Text(String(store.index.numbers[channel.id] ?? 0) + "  " + channel.name).font(Onest.captionB).foregroundStyle(store.palette.accent)
                if let now = store.currentProgramme(channel.id) {
                    Text(now.title).font(Onest.title3B).lineLimit(brief && low ? 1 : 2)
                    HStack {
                        Text(clock(now.start) + " – " + clock(now.stop))
                        Spacer()
                        Text(store.t("mate_left", String(max(0, Int((now.stop - time.date.timeIntervalSince1970) / 60)))))
                    }.font(Onest.caption).foregroundStyle(store.palette.secondary)
                    ProgressView(value: min(1, max(0, (time.date.timeIntervalSince1970 - now.start) / max(1, now.stop - now.start)))).tint(store.palette.accent)
                    if !now.detail.isEmpty && !(brief && low) { Text(now.detail).font(Onest.footnote).foregroundStyle(store.palette.secondary).lineLimit(3) }
                } else { Text(store.t("mate_no_guide")).font(Onest.headline) }
            }.padding(14).frame(maxWidth: .infinity, alignment: .leading).glass(20)
        }
    }

    private func line(_ item: ProgrammeItem, _ channel: ChannelItem) -> some View {
        let now = Date().timeIntervalSince1970, past = item.stop <= now, live = item.start <= now && !past
        return Button { if past { store.openChannel(channel, programme: item) } else if live { store.openChannel(channel) } else { schedule = channel } } label: {
            HStack(spacing: 12) {
                Text(clock(item.start)).font(Onest.captionB.monospacedDigit()).foregroundStyle(live ? store.palette.accent : store.palette.secondary).frame(width: 48, alignment: .leading)
                Text(item.title).font(Onest.subheadline).lineLimit(1).opacity(past ? 0.65 : 1)
                Spacer(minLength: 0)
                if past { Image(systemName: "clock.arrow.circlepath").font(.system(size: 12)).foregroundStyle(store.palette.accent) }
            }.padding(.horizontal, 12).frame(minHeight: 38).contentShape(Rectangle())
                .background { if live { RoundedRectangle(cornerRadius: 12, style: .continuous).fill(store.palette.accent.opacity(0.18)) } }
        }.buttonStyle(.plain).disabled(past && !channel.catchup)
    }

    private func clock(_ time: Double) -> String { Date(timeIntervalSince1970: time).shown(date: .omitted, time: .shortened) }

    private func round(_ symbol: String, _ title: String, run: @escaping () -> Void) -> some View {
        Button(action: run) { GlassIcon(symbol: symbol, size: 50) }.buttonStyle(.plain).accessibilityLabel(store.t(title))
    }
}

/// Mate на телефоне: картинка канала и передача сверху, категории строкой, каналы списком.
struct MatePhone: View {
    @EnvironmentObject var store: AppStore
    @AppStorage("showSport") private var showSport = false
    @Environment(\.verticalSizeClass) private var tall
    @AppStorage("favoriteRows") private var favoriteRows = false
    @State private var category = ChannelLists.all
    @State private var channels: [ChannelItem] = []
    @State private var chosen: String?
    @State private var page: VizoRoute?
    @State private var menu = false
    @State private var look = false
    @State private var adding = false
    @State private var closed: String?
    @State private var pin = ""

    private var channel: ChannelItem? { chosen.flatMap { store.index.byID[$0] } ?? channels.first }
    private var sections: [(String, String, VizoRoute)] { [
        ("magnifyingglass", "vizo_search", .search), ("calendar", "vizo_guide", .guide), ("film", "vizo_movies", .movies), ("play.rectangle.on.rectangle", "vizo_series", .series),
        ("soccerball", "vizo_sport", .sport), ("arrow.down.circle", "vizo_downloads", .local), ("square.stack", "vizo_playlists", .playlists),
        ("appletvremote.gen4", "vizo_remote", .remote), ("person", "profile_own", .profile),
    ].filter { showSport || $0.1 != "vizo_sport" } }

    var body: some View {
        VStack(spacing: 10) {
            bar
            if store.activeSource == nil { empty }
            else if tall == .compact {
                HStack(alignment: .top, spacing: 14) {
                    ScrollView(showsIndicators: false) { pane }.frame(width: 300)
                    VStack(spacing: 8) { chips; list }
                }
            } else { pane; chips; list }
        }
        .padding(.horizontal, 14).padding(.top, 6)
        .foregroundStyle(store.palette.text).background(CanvasBackground())
        .fullScreenCover(isPresented: Binding(get: { page != nil }, set: { if !$0 { page = nil } })) { MatePage(page: $page) }
        .sheet(isPresented: $menu) { sheet.presentationDetents([.large]) }
        .sheet(isPresented: $look) { LookSheet().environmentObject(store) }
        .fullScreenCover(isPresented: $adding, onDismiss: { store.clearVerification() }) {
            SourceEditor(source: .blank(profile: store.currentProfile?.id ?? "guest")) { adding = false }.environmentObject(store)
        }
        .onChange(of: store.playing) { if $0 != nil { page = nil } }
        .onChange(of: store.playingMovie) { if $0 != nil { page = nil } }
        .onChange(of: store.returned) { _ in chosen = store.recent.first ?? chosen }
        .task(id: [store.index.identity.uuidString, category, category == ChannelLists.recent ? store.recent.first ?? "" : ""]) {
            let index = store.index, category = category, recent = store.recent
            let found = await Task.detached(priority: .userInitiated) { ChannelLists.list(index, category: category, recent: recent) }.value
            guard !Task.isCancelled else { return }
            channels = found
            if !found.contains(where: { $0.id == chosen }) { chosen = found.first { $0.id == recent.first }?.id ?? found.first?.id }
        }
        .alert(store.t("pin"), isPresented: Binding(get: { closed != nil }, set: { if !$0 { closed = nil } })) {
            SecureField(store.t("pin"), text: $pin)
            Button(store.t("check")) {
                if let name = closed { if store.parentalMatches(pin) { store.unlockedGroups.insert(name); category = name } else { store.errorText = store.t("pinRejected") } }
                pin = ""
                closed = nil
            }
            Button(store.t("cancel"), role: .cancel) { pin = ""; closed = nil }
        }
    }

    private var bar: some View {
        HStack(spacing: 10) {
            Button { menu = true } label: { AppMark(size: 38) }.accessibilityLabel(store.t("vizo_menu")).accessibilityIdentifier("mate-menu")
            VStack(alignment: .leading, spacing: 1) {
                Text(store.activeSource?.name ?? "YAiPlayer Mate").font(Onest.subheadlineB).lineLimit(1)
                Text(store.currentProfile.map(store.profileLabel) ?? "").font(Onest.caption).foregroundStyle(store.palette.secondary).lineLimit(1)
            }
            Spacer()
            if store.loading || store.guideLoading { ProgressView() }
            Button { go(.search) } label: { GlassIcon(symbol: "magnifyingglass", size: 40) }.accessibilityLabel(store.t("vizo_search")).accessibilityIdentifier("mate-vizo_search")
            Button { go(.guide) } label: { GlassIcon(symbol: "calendar", size: 40) }.accessibilityLabel(store.t("vizo_guide")).accessibilityIdentifier("mate-vizo_guide")
        }.buttonStyle(.plain)
    }

    private var pane: some View { NowPane(channel: channel, refresh: { Task { await store.refreshActive() } }, guide: { go(.guide) }, brief: true).fixedSize(horizontal: false, vertical: true) }

    private func go(_ route: VizoRoute) { store.pausePreview(); page = route }

    private var chips: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            LazyHStack(spacing: 8) {
                chip("vizo_all", ChannelLists.all)
                chip("vizo_favorites", ChannelLists.favorites)
                chip("vizo_history", ChannelLists.recent)
                if !store.index.archived.isEmpty { chip("vizo_archive", ChannelLists.archive) }
                ForEach(store.index.names, id: \.self) { name in
                    let locked = store.hasPin && store.lockedGroups.contains(name) && !store.unlockedGroups.contains(name)
                    pill((locked ? "🔒 " : "") + store.groupName(name), category == name) { if locked { closed = name } else { category = name } }.accessibilityIdentifier("mate-group")
                }
            }.padding(.horizontal, 2)
        }.frame(height: 40)
    }

    private func chip(_ title: String, _ id: String) -> some View { pill(store.t(title), category == id) { category = id } }

    private func pill(_ title: String, _ on: Bool, run: @escaping () -> Void) -> some View {
        Button(action: run) {
            Text(title).font(Onest.subheadlineB).lineLimit(1).padding(.horizontal, 14).frame(height: 36).foregroundStyle(on ? Theme.onAccent : store.palette.text)
                .background { if on { Capsule().fill(store.palette.accent) } }.glass(18)
        }.buttonStyle(.plain).accessibilityAddTraits(on ? .isSelected : [])
    }

    private var list: some View {
        ScrollViewReader { proxy in
            ScrollView(showsIndicators: false) {
                if store.loading && channels.isEmpty { LoadingChannels() }
                else if store.catalogReady && channels.isEmpty { Text(store.t(category == ChannelLists.favorites ? "favorites_hint" : "vizo_no_channels")).font(Onest.subheadline).foregroundStyle(store.palette.secondary).padding(.top, 20) }
                if category == ChannelLists.favorites && !favoriteRows {
                    FavoriteViewButton().frame(maxWidth: .infinity, alignment: .trailing)
                    FavoriteTiles(channels: channels) { item in if channel?.id == item.id { store.openChannel(item, from: channels) } else { chosen = item.id } }
                } else {
                    if category == ChannelLists.favorites { FavoriteViewButton().frame(maxWidth: .infinity, alignment: .trailing) }
                    LazyVStack(spacing: 8) { ForEach(channels) { row($0) } }.padding(.vertical, 4).padding(.horizontal, 3)
                }
            }
            .onChange(of: store.returned) { _ in if let chosen { proxy.scrollTo(chosen, anchor: .center) } }
        }
    }

    /// Первое касание выбирает, второе открывает — как на планшете и приставке.
    private func row(_ item: ChannelItem) -> some View {
        let active = channel?.id == item.id
        return Button { if active { store.openChannel(item, from: channels) } else { chosen = item.id } } label: {
            HStack(spacing: 11) {
                ChannelLogo(channel: item, width: 48, height: 38)
                VStack(alignment: .leading, spacing: 4) { Text(item.name).font(Onest.subheadlineB).lineLimit(1); ProgrammeSummary(channel: item) }
                Spacer(minLength: 0)
                if item.favorite { Image(systemName: "heart.fill").font(.system(size: 12)).foregroundStyle(store.palette.accent) }
            }.padding(.horizontal, 12).frame(maxWidth: .infinity, minHeight: 60).background { if active { RoundedRectangle(cornerRadius: 18, style: .continuous).fill(store.palette.accent.opacity(0.24)) } }
                .glass(18).neon(active, 18).contentShape(Rectangle())
        }
        .buttonStyle(.plain).id(item.id).accessibilityIdentifier("live-" + item.id).accessibilityAddTraits(active ? .isSelected : [])
        .contextMenu { Button { store.toggleFavorite(item) } label: { Label(store.t("favorites"), systemImage: item.favorite ? "heart.slash" : "heart") } }
    }

    private var sheet: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 12) {
                    AppMark(size: 42)
                    VStack(alignment: .leading) { Text("YAiPlayer Mate").font(Onest.headline); Text(AppInfo.version).font(Onest.caption).foregroundStyle(store.palette.accent) }
                }.padding(.bottom, 12)
                ForEach(sections, id: \.1) { item in line(item.0, item.1) { after { go(item.2) } } }
                line("paintpalette", "shell_appearance") { after { look = true } }
                line("gearshape", "vizo_full_settings") { after { store.pausePreview(); store.showSettings = true } }
                line("rectangle.portrait.and.arrow.right", "profileChange") { after { store.leaveProfile() } }
            }.padding(20)
        }.foregroundStyle(store.palette.text).background(CanvasBackground())
    }

    /// Новый экран открывается, когда лист уже закрылся: два сразу iOS не показывает.
    private func after(_ run: @escaping () -> Void) {
        menu = false
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.45, execute: run)
    }

    private func line(_ symbol: String, _ title: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 14) {
                Image(systemName: symbol).font(.system(size: 18)).foregroundStyle(store.palette.accent).frame(width: 28)
                Text(store.t(title)).font(Onest.bodyB)
                Spacer(minLength: 0)
            }.padding(.horizontal, 12).frame(minHeight: 50).contentShape(Rectangle())
        }.buttonStyle(.plain).accessibilityIdentifier("mate-line-" + title)
    }

    private var empty: some View {
        VStack(alignment: .leading, spacing: 14) {
            Text(store.t("vizo_add")).font(Onest.titleB)
            Text(store.t("vizo_empty")).font(Onest.body).foregroundStyle(store.palette.secondary)
            Button { adding = true } label: { Label(store.t("hub_add"), systemImage: "plus") }.buttonStyle(MainButton()).accessibilityIdentifier("mate-add")
            Button(store.t("demo")) { Task { await store.loadDemo() } }.buttonStyle(GlassChip()).disabled(store.loading).accessibilityIdentifier("load-demo")
            if store.loading { ProgressView() }
        }.frame(maxHeight: .infinity)
    }
}

/// Пустой список во время загрузки не должен выглядеть как «каналов нет».
struct LoadingChannels: View {
    @EnvironmentObject var store: AppStore
    var body: some View {
        VStack(spacing: 10) { ProgressView(); Text(store.t("ch_loading")).font(Onest.subheadline).foregroundStyle(store.palette.secondary) }
            .frame(maxWidth: .infinity).padding(.top, 24)
    }
}
