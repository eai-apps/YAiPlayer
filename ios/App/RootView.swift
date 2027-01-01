// Copyright (C) 2026 YAi. All rights reserved.
import SwiftUI

struct RootView: View {
    @EnvironmentObject var store: AppStore
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.horizontalSizeClass) private var sizeClass
    @AppStorage("reduceMotion") private var reduceMotion = false
    @AppStorage("largerText") private var largerText = false
    @Environment(\.dynamicTypeSize) private var systemSize
    @State private var unlockPin = ""

    // Keep a single cover while switching channels or advancing the queue.
    /// Большой iPhone боком называет себя «широким», но это не iPad: там остаётся телефонная раскладка.
    private var wide: Bool { sizeClass == .regular && UIDevice.current.userInterfaceIdiom == .pad }

    private var presentingPlayer: Binding<Bool> {
        Binding(
            get: { store.playing != nil || store.playingMovie != nil },
            set: { visible in
                guard !visible else { return }
                store.closePlayer()
            }
        )
    }

    var body: some View {
        Group {
            if store.currentProfile == nil {
                WhoView()
            } else if store.guestStart {
                GuestStartView()
            } else if store.shell == "mate" && store.mode != "lite" {
                // Четыре колонки помещаются на iPad в горизонтали; на телефоне те же части стоят друг под другом.
                GeometryReader { area in
                    if !wide { MatePhone() } else if area.size.width > area.size.height { MateShell() } else { VizoShell() }
                }
            } else if store.shell != "classic" && store.mode != "lite" {
                VizoShell()
            } else if wide {
                PadShell()
            } else {
                PhoneShell()
            }
        }
        .font(Onest.body).tint(store.palette.accent)
        .environment(\.dynamicTypeSize, largerText ? max(systemSize, .xxLarge) : systemSize)
        .onChange(of: scenePhase) { phase in if phase == .active { Task { await store.refreshIfDue() } } }
        .transaction { if reduceMotion { $0.disablesAnimations = true } }
        .background(store.palette.bg.ignoresSafeArea())
        .fullScreenCover(isPresented: presentingPlayer) {
            PlaybackSurface().environmentObject(store).environmentObject(store.account)
        }
        .fullScreenCover(isPresented: $store.showSettings, onDismiss: {
            guard let item = store.pendingLocalPlayback else { return }
            store.pendingLocalPlayback = nil
            Task { await store.launchVideo(item, episode: false) }
        }) {
            SettingsView().environmentObject(store).environmentObject(store.account).tint(store.palette.accent)
        }
        .alert(store.t("error"), isPresented: Binding(get: { store.errorText != nil }, set: { if !$0 { store.errorText = nil } })) { Button("OK") { store.errorText = nil } } message: { Text(store.errorText ?? "") }
        .alert(store.t("pin"), isPresented: Binding(get: { store.pendingLocked != nil }, set: { if !$0 { store.pendingLocked = nil } })) {
            SecureField(store.t("pin"), text: $unlockPin)
            Button(store.t("check")) {
                if let channel = store.pendingLocked, store.parentalMatches(unlockPin) {
                    store.openChannel(channel, programme: store.pendingProgramme, unlocked: true, from: store.pendingQueue)
                } else { store.errorText = store.t("pinRejected") }
                store.pendingProgramme = nil
                unlockPin = ""
                store.pendingLocked = nil
            }
            Button(store.t("cancel"), role: .cancel) {
                unlockPin = ""
                store.pendingLocked = nil
            }
        }
    }
}

private struct PlaybackSurface: View {
    @EnvironmentObject var store: AppStore

    var body: some View {
        ZStack {
            if let channel = store.playing {
                let url = store.catchupURL ?? channel.url
                let live = store.catchupURL == nil
                PlayerView(title: store.catchupTitle ?? channel.name, url: url, isLive: live)
                    .id((live ? "live-" : "archive-") + url)
            } else if let movie = store.playingMovie {
                PlayerView(title: movie.name, url: movie.url, isLive: false).id(movie.id)
            }
        }
        .backSwipe { store.closePlayer() }
        .onDisappear { Orientation.release() }
    }
}

struct PhoneShell: View {
    @EnvironmentObject var store: AppStore
    @State private var tab = "home"

    var body: some View {
        NavigationStack {
        VStack(spacing: 0) {
            Group {
                switch tab {
                case "live": LiveView()
                case "guide": GuideView()
                case "sport": SportView()
                case "library": LibraryTabs()
                case "favorites": ChannelCollection(mode: "favorites")
                case "local": LocalFilesView()
                default: HomeView()
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            PhoneTabs(tab: tab) { tab = $0 }
                .onChange(of: store.requestedTab) { requested in
                    guard let requested else { return }
                    store.requestedTab = nil
                    tab = requested
                }
            .onAppear { if store.mode == "lite" || UserDefaults.standard.bool(forKey: "startLive") { tab = "live" } }
            .onChange(of: store.mode) { if $0 == "lite" || tab == "favorites" { tab = "live" } }
        }
        .background(CanvasBackground())
        }
    }

}

/// «Библиотека» телефона: фильмы и сериалы одной вкладкой.
struct LibraryTabs: View {
    @EnvironmentObject var store: AppStore
    @AppStorage("libraryKind") private var kind = "movies"
    var body: some View {
        VStack(spacing: 0) {
            Picker(store.t("library"), selection: $kind) {
                Text(store.t("movies")).tag("movies")
                Text(store.t("series")).tag("series")
            }.pickerStyle(.segmented).padding(.horizontal).padding(.top, 10).accessibilityIdentifier("library-kind")
            LibraryView(series: kind == "series").id(kind)
        }.background(CanvasBackground())
    }
}

struct PhoneTabs: View {
    @EnvironmentObject var store: AppStore
    let tab: String
    @AppStorage("showSport") private var showSport = false
    let select: (String) -> Void

    var body: some View {
            HStack {
                if store.mode != "lite" { tabButton("home", "house", store.t("home")) }
                tabButton("live", "tv", store.t("live"))
                if store.mode != "lite" && showSport { tabButton("sport", "trophy", store.t("sport")) }
                tabButton("guide", "calendar", store.t("guide"))
                if store.mode != "lite" {
                    tabButton("library", "film.stack", store.t("library"))
                } else {
                    tabButton("favorites","heart.fill",store.t("favorites"))
                    Button { if tab == "settings" { store.showSettings = false } else { store.showSettings = true } } label: {
                        VStack(spacing: 2) {
                            Image(systemName: "gear")
                            Text(store.t("settings")).font(Onest.caption2).lineLimit(1)
                        }.frame(maxWidth: .infinity).padding(.vertical,7)
                        .background { if tab == "settings" { Capsule().fill(Theme.accent.opacity(0.26)) } }
                    }.foregroundStyle(store.palette.text).accessibilityLabel(store.t("settings")).accessibilityIdentifier("lite-settings")
                }
            }
            .padding(.vertical, 6).padding(.horizontal, 6)
            .background(.ultraThinMaterial,in: Capsule()).glass(34)
            .padding(.horizontal, 10).padding(.bottom,5)
    }

    private func tabButton(_ id: String, _ icon: String, _ title: String) -> some View {
        Button {
            select(id)
        } label: {
            VStack(spacing: 2) {
                Image(systemName: icon)
                Text(title).font(Onest.caption2).lineLimit(1).minimumScaleFactor(0.65)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 7)
            .foregroundStyle(tab == id ? Theme.accent : store.palette.text)
            .background { if tab == id { Capsule().fill(Theme.accent.opacity(0.20)) } }
        }
        .accessibilityLabel(title)
        .accessibilityAddTraits(tab == id ? .isSelected : [])
        .accessibilityIdentifier((tab == "settings" ? "settings-tab-" : "tab-") + id)
    }
}

