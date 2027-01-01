// Copyright (C) 2026 YAi. All rights reserved.
import SwiftUI

/// «Кто смотрит?»: аккаунт, профили этого устройства, гости, пульт и настройки. Ниже — тема.
struct WhoView: View {
    @EnvironmentObject var store: AppStore
    @EnvironmentObject var account: Account
    @Environment(\.horizontalSizeClass) private var width
    @State private var adding = false
    @State private var remote = false
    @State private var signing = false
    @State private var mine = false
    @State private var asked: Profile?
    @State private var pin = ""

    private var local: [Profile] { store.profiles.filter { $0.serverID == nil && !store.hiddenProfileIDs.contains($0.id) } }

    var body: some View {
        GeometryReader { area in
            let wide = width == .regular
            ScrollView {
                VStack(spacing: wide ? 26 : 20) {
                    Brand(size: wide ? 58 : 38)
                    VStack(spacing: 8) {
                        Text(store.t("who")).font(Onest.size(wide ? 40 : 32, .semibold, like: .largeTitle))
                        Text(store.t("who_help")).font(Onest.subheadline).foregroundStyle(store.palette.secondary).multilineTextAlignment(.center)
                    }
                    LazyVGrid(columns: wide ? [GridItem(.adaptive(minimum: 140, maximum: 170), spacing: 20)] : [GridItem(.flexible()), GridItem(.flexible())], spacing: 20) {
                        tile(store.t(account.session == nil ? "acc_enter_tile" : "acc_yours"), account.session?.login, "account-tile") {
                            if account.session == nil { signing = true } else { mine = true }
                        } icon: { ring(account.session == nil ? "person.badge.plus" : "person.crop.circle.badge.checkmark") }
                        ForEach(local) { profile in
                            tile(store.profileLabel(profile), playlist(profile), "profile-" + profile.id) { choose(profile) } icon: {
                                ProfileAvatar(profile: profile, size: 96, letter: store.profileLabel(profile))
                            }
                        }
                        tile(store.t("remote"), nil, "open-remote") { remote = true } icon: { ring("appletvremote.gen4") }
                        tile(store.t("settings"), nil, "open-settings") { store.showSettings = true } icon: { ring("slider.horizontal.3") }
                    }.frame(maxWidth: wide ? 900 : 420)
                    Text(store.t("shell_appearance")).font(Onest.headline).foregroundStyle(store.palette.accent)
                    LookSelector()
                    Button { adding = true } label: { Label(store.t("profile_new"), systemImage: "plus") }.buttonStyle(GlassChip()).accessibilityIdentifier("new-profile")
                    Text(AppInfo.version).font(Onest.caption).foregroundStyle(store.palette.secondary)
                }
                .padding(.horizontal, 20).padding(.vertical, 24).frame(maxWidth: .infinity, minHeight: area.size.height)
            }
        }
        .foregroundStyle(store.palette.text)
        .background(CanvasBackground())
        .sheet(isPresented: $adding) { NavigationStack { ProfileEditor(profile: nil) }.environmentObject(store) }
        .sheet(isPresented: $remote) { NavigationStack { RemoteView().toolbar { Button(store.t("cancel")) { remote = false } } }.environmentObject(store) }
        .sheet(isPresented: $signing) { NavigationStack { SignInView() }.environmentObject(store).environmentObject(account) }
        .sheet(isPresented: $mine) {
            NavigationStack { AccountView(choose: { profile in mine = false; choose(profile) }).toolbar { Button(store.t("cancel")) { mine = false } } }
                .environmentObject(store).environmentObject(account)
        }
        .alert(store.t("pin"), isPresented: Binding(get: { asked != nil }, set: { if !$0 { asked = nil } })) {
            SecureField(store.t("pin"), text: $pin)
            Button(store.t("check")) {
                if let profile = asked { if store.pinMatches(profile, pin) { store.select(profile) } else { store.errorText = store.t("pinRejected") } }
                pin = ""
                asked = nil
            }
            Button(store.t("cancel"), role: .cancel) { asked = nil }
        }
    }

    private func playlist(_ profile: Profile) -> String? { store.sources.first { $0.profileId == profile.id }?.name }

    private func choose(_ profile: Profile) {
        guard (profile.pin ?? "").isEmpty else {
            pin = ""
            // Окно аккаунта ещё закрывается: вопрос о PIN показываем следом.
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.6) { asked = profile }
            return
        }
        store.select(profile)
        // Гостю без регистрации, пока источников меньше двух, сначала плитки.
        if profile.guest && account.session == nil && !store.guestFull { store.guestStart = true }
    }

    private func ring(_ symbol: String) -> some View {
        Image(systemName: symbol).font(.system(size: 32, weight: .light)).frame(width: 96, height: 96)
            .background(Circle().fill(.white.opacity(0.04))).overlay(Circle().stroke(store.palette.text.opacity(0.28), lineWidth: 1.5))
    }

    private func tile<Icon: View>(_ title: String, _ detail: String?, _ id: String, action: @escaping () -> Void, @ViewBuilder icon: () -> Icon) -> some View {
        let picture = icon()
        return Button(action: action) {
            VStack(spacing: 8) {
                picture
                Text(title).font(Onest.headline).lineLimit(1).minimumScaleFactor(0.8)
                if let detail { Text(detail).font(Onest.caption).foregroundStyle(store.palette.secondary).lineLimit(1) }
            }.frame(maxWidth: .infinity).contentShape(Rectangle())
        }.buttonStyle(.plain).hoverEffect(.lift).accessibilityElement(children: .ignore).accessibilityLabel(title).accessibilityAddTraits(.isButton).accessibilityIdentifier(id)
    }
}

/// Что сделать гостю: первый плейлист, второй плейлист или портал, аккаунт.
struct GuestStartView: View {
    @EnvironmentObject var store: AppStore
    @EnvironmentObject var account: Account
    @State private var editing: SourceRecord?
    @State private var signing = false

    private var mine: [SourceRecord] { store.sources.filter { !$0.isDemo && ($0.shared || Profile.guests.contains($0.profileId)) } }

    var body: some View {
        GeometryReader { area in
            ScrollView {
                VStack(spacing: 20) {
                    Brand(size: 38)
                    Text(store.t("w_guest_hint")).font(Onest.subheadline).foregroundStyle(store.palette.secondary).multilineTextAlignment(.center)
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 220, maximum: 300), spacing: 14)], spacing: 14) {
                        slot(0, "guest_first", "square.stack", "guest-first")
                        slot(1, "guest_second", "tv", "guest-second")
                        tile(store.t("guest_account"), store.t("guest_account_hint"), "person.badge.plus", "guest-account") { signing = true }
                    }.frame(maxWidth: 940)
                    Button(store.t("guest_continue")) { store.guestStart = false }.buttonStyle(GlassChip()).accessibilityIdentifier("guest-continue")
                    Button(store.t("cancel")) { store.leaveProfile() }.font(Onest.subheadline).foregroundStyle(store.palette.secondary).accessibilityIdentifier("guest-back")
                }.padding(20).frame(maxWidth: .infinity, minHeight: area.size.height)
            }
        }
        .foregroundStyle(store.palette.text)
        .background(CanvasBackground())
        .fullScreenCover(item: $editing, onDismiss: { store.clearVerification() }) { source in
            SourceEditor(source: source) { editing = nil }.environmentObject(store)
        }
        .sheet(isPresented: $signing) { NavigationStack { SignInView() }.environmentObject(store).environmentObject(account) }
        .onChange(of: account.session?.id) { id in if id != nil { store.leaveProfile() } }
    }

    private func slot(_ number: Int, _ key: String, _ symbol: String, _ id: String) -> some View {
        let source = number < mine.count ? mine[number] : nil
        return tile(source?.name ?? store.t(key), source.map { store.t($0.kind) }, source == nil ? symbol : "checkmark.circle.fill", id) {
            if let source {
                // У каждого источника свой гость: переходим в него.
                if let owner = store.profiles.first(where: { $0.id == source.profileId }), owner.id != store.currentProfile?.id { store.select(owner) }
                store.activate(source)
                store.guestStart = false
            }
            else { editing = .blank(profile: store.currentProfile?.id ?? "guest") }
        }
    }

    private func tile(_ title: String, _ detail: String?, _ symbol: String, _ id: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(spacing: 10) {
                Image(systemName: symbol).font(.system(size: 30, weight: .light)).foregroundStyle(store.palette.accent)
                Text(title).font(Onest.headline).multilineTextAlignment(.center).lineLimit(3)
                if let detail { Text(detail).font(Onest.caption).foregroundStyle(store.palette.secondary).multilineTextAlignment(.center) }
            }.padding(16).frame(maxWidth: .infinity, minHeight: 136).glass(22).contentShape(Rectangle())
        }.buttonStyle(.plain).hoverEffect(.lift).accessibilityElement(children: .ignore).accessibilityLabel(title).accessibilityAddTraits(.isButton).accessibilityIdentifier(id)
    }
}

enum AppInfo {
    static var version: String {
        let short = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? ""
        let build = Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String ?? ""
        return short + " (" + build + ")"
    }

    /// Журнал с общими сведениями; адреса и пароли из него уже убраны.
    @MainActor static func report(_ store: AppStore) -> String {
        var system = utsname()
        uname(&system)
        let model = withUnsafeBytes(of: &system.machine) { String(decoding: $0.prefix { $0 != 0 }, as: UTF8.self) }
        var head = ["YAiPlayer iOS " + version]
        head.append("\(model) · iOS \(UIDevice.current.systemVersion)")
        head.append("theme \(store.shell) · \(store.language)")
        head.append("sources \(store.sources.count) · channels \(store.channels.count) · videos \(store.movies.count)")
        let size = ByteCountFormatter.string(fromByteCount: store.guideSize, countStyle: .file)
        head.append("guide \(store.guideCount) · db \(size)")
        let state: String = store.account.session == nil ? "no" : (store.account.lastError ?? "ok")
        head.append("account " + state)
        return (head + [""] + store.log).joined(separator: "\n")
    }
}

/// Планшет, тема «Классика»: узкая полоса значков слева, как на приставке.
struct PadShell: View {
    @EnvironmentObject var store: AppStore
    @State private var section = "home"
    @AppStorage("showSport") private var showSport = false

    private var items: [(String, String, String)] {
        let all = [("search", "magnifyingglass", "search"), ("home", "house", "home"), ("live", "tv", "live"), ("favorites", "heart", "favorites"), ("recent", "clock", "recent"),
                   ("sport", "trophy", "sport"), ("guide", "calendar", "guide"), ("movies", "film", "movies"), ("series", "play.rectangle.on.rectangle", "series"),
                   ("multi", "square.grid.2x2", "multi"), ("local", "arrow.down.circle", "local"), ("sources", "square.stack", "sources"), ("remote", "appletvremote.gen4", "remote")]
        let shown = showSport ? all : all.filter { $0.0 != "sport" }
        return store.mode == "lite" ? shown.filter { !["home", "movies", "series"].contains($0.0) } : shown
    }

    var body: some View {
        HStack(spacing: 0) {
            rail
            NavigationStack { screen.id(section) }
        }
        .background(CanvasBackground())
        .onAppear { if store.mode == "lite" || UserDefaults.standard.bool(forKey: "startLive") { section = "live" } }
        .onChange(of: store.mode) { if $0 == "lite" { section = "live" } }
        .onChange(of: store.requestedTab) { if let next = $0 { store.requestedTab = nil; section = next } }
    }

    private var rail: some View {
        VStack(spacing: 6) {
            Button { store.leaveProfile() } label: { AppMark(size: 38) }.accessibilityLabel(store.t("profileChange")).accessibilityIdentifier("side-profiles").padding(.bottom, 6)
            ScrollView(showsIndicators: false) {
                VStack(spacing: 4) { ForEach(Array(items.enumerated()), id: \.element.0) { place, item in button(item, place) } }
            }
            Button { store.showSettings = true } label: { Image(systemName: "gearshape").font(.system(size: 19)).frame(width: 46, height: 46) }
                .accessibilityLabel(store.t("settings")).accessibilityIdentifier("side-settings").keyboardShortcut(",", modifiers: .command)
            NavigationStackButton()
        }
        .buttonStyle(.plain).foregroundStyle(store.palette.text).padding(.vertical, 12).frame(width: 64).glass(32).padding(.leading, 12).padding(.vertical, 10)
    }

    private func button(_ item: (String, String, String), _ place: Int) -> some View {
        let active = section == item.0
        return Button { section = item.0 } label: {
            Image(systemName: item.1).font(.system(size: 19, weight: active ? .semibold : .regular)).foregroundStyle(active ? store.palette.accent : store.palette.text)
                .frame(width: 46, height: 46).background { if active { RoundedRectangle(cornerRadius: 15, style: .continuous).fill(store.palette.accent.opacity(0.20)) } }.contentShape(Rectangle())
        }
        .hoverEffect(.highlight).accessibilityLabel(store.t(item.2)).accessibilityIdentifier("side-" + item.0).accessibilityAddTraits(active ? .isSelected : [])
        .keyboardShortcut(KeyEquivalent(Array("fhltrsgvemdpc")[place % 13]), modifiers: .command)
    }

    @ViewBuilder private var screen: some View {
        switch section {
        case "live": LiveView()
        case "guide": GuideView()
        case "movies": LibraryView(series: false)
        case "series": LibraryView(series: true)
        case "search": SearchView()
        case "favorites", "recent": ChannelCollection(mode: section)
        case "sport": SportView()
        case "multi": MultiScreen()
        case "remote": RemoteView()
        case "sources": SourcesView()
        case "local": LocalFilesView()
        default: HomeView()
        }
    }
}

/// Аватар внизу полосы: открывает настройки профиля.
private struct NavigationStackButton: View {
    @EnvironmentObject var store: AppStore
    @State private var open = false
    var body: some View {
        Button { open = true } label: { ProfileAvatar(profile: store.currentProfile, size: 40) }.accessibilityLabel(store.t("profile_own")).accessibilityIdentifier("side-profile")
            .sheet(isPresented: $open) { NavigationStack { ProfileHub().toolbar { Button(store.t("cancel")) { open = false } } }.environmentObject(store).environmentObject(store.account) }
    }
}
