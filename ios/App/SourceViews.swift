// Copyright (C) 2026 YAi. All rights reserved.
import YAiCore
import SwiftUI
import UniformTypeIdentifiers

/// Плейлисты и порталы: какой открыт, когда обновлён, кому виден.
struct SourcesView: View {
    @EnvironmentObject var store: AppStore
    @State private var editing: SourceRecord?
    @State private var message: String?
    @State private var deleting: SourceRecord?

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                if let first = store.guideOffers.first, let source = store.sourcesForCurrent().first(where: { $0.id == first }) { offer(source) }
                if store.currentProfile?.guest == true { Text(store.t("w_guest_hint")).font(Onest.footnote).foregroundStyle(store.palette.secondary) }
                ForEach(store.sourcesForCurrent()) { source in card(source) }
                Button { editing = .blank(profile: store.currentProfile?.id ?? "guest") } label: {
                    Label(store.t("hub_add"), systemImage: "plus").font(Onest.headline).foregroundStyle(Theme.onAccent)
                        .padding(.horizontal, 22).frame(minHeight: 48).background(spectrum, in: Capsule())
                }.buttonStyle(.plain).accessibilityIdentifier("add-source")
                if store.loading { ProgressView() }
            }.padding(16).frame(maxWidth: 720, alignment: .leading).frame(maxWidth: .infinity)
        }
        .foregroundStyle(store.palette.text)
        .background(CanvasBackground())
        .navigationTitle(store.t("library_sources")).navigationBarTitleDisplayMode(.inline)
        .fullScreenCover(item: $editing, onDismiss: { store.clearVerification() }) { source in
            SourceEditor(source: source) { editing = nil }.environmentObject(store)
        }
        .alert(store.t("error"), isPresented: Binding(get: { message != nil }, set: { if !$0 { message = nil } })) {
            Button("OK") { message = nil }
        } message: { Text(message ?? "") }
        .confirmationDialog(store.t("library_delete_source"), isPresented: Binding(get: { deleting != nil }, set: { if !$0 { deleting = nil } }), titleVisibility: .visible, presenting: deleting) { source in
            Button(store.t("delete"), role: .destructive) { store.removeSource(source) }
        } message: { source in
            Text(([store.account.session != nil && source.rev != nil ? store.t("delete_everywhere") : ""]
                + store.profilesLost(with: source).map { store.t("delete_profile_too", store.profileLabel($0)) }).filter { !$0.isEmpty }.joined(separator: " "))
        }
    }

    private func offer(_ source: SourceRecord) -> some View {
        VStack(alignment: .leading, spacing: 9) {
            Text(source.name).font(Onest.headline)
            Text(store.t("reserve_offer")).font(Onest.footnote).foregroundStyle(store.palette.secondary)
            HStack {
                Button(store.t("reserve_load")) { store.setReserve(source, true) }.accessibilityIdentifier("guide-reserve")
                Button(store.t("edit")) { editing = source }
                Button(store.t("guideOfferLater")) { store.skipOffer(source) }
            }.buttonStyle(GlassChip())
        }.padding(16).frame(maxWidth: .infinity, alignment: .leading).glass(24)
    }

    private func card(_ source: SourceRecord) -> some View {
        let active = source.id == store.activeSourceID
        return VStack(alignment: .leading, spacing: 12) {
            Button { if source.enabled && !active { store.activate(source) } } label: {
                HStack(alignment: .top) {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(source.name).font(Onest.headline).lineLimit(2)
                        if let time = source.updatedAt { Text(store.t("library_last_refresh", Self.stamp(time))).font(Onest.caption).foregroundStyle(store.palette.secondary) }
                        if let time = source.expiresAt { Text(store.t("expires", Date(timeIntervalSince1970: time).shown(date: .numeric, time: .omitted))).font(Onest.caption).foregroundStyle(store.palette.secondary) }
                        if source.shared { Label(store.t("everyone"), systemImage: "person.2").font(Onest.caption).foregroundStyle(VizoStyle.mint) }
                    }
                    Spacer()
                    badge(store.t(source.kind), .secondary)
                    if !source.enabled { badge(store.t("disabled"), .secondary) } else if active { badge(store.t("x_active"), Theme.accent) } else { badge(store.t("openPlaylist"), Theme.accent) }
                }.contentShape(Rectangle())
            }.buttonStyle(.plain).accessibilityIdentifier("open-source").accessibilityAddTraits(active ? .isSelected : [])
            HStack(spacing: 10) {
                Button { Task { message = await store.checkAndSave(source) } } label: { Label(store.t("refresh"), systemImage: "arrow.clockwise") }
                    .buttonStyle(GlassChip()).disabled(store.loading || !source.enabled).accessibilityIdentifier("refresh-source")
                Spacer(minLength: 0)
                round("pencil", store.t("edit"), "edit-source") { editing = source }.disabled(source.isDemo)
                round("power", store.t(source.enabled ? "turnOff" : "turnOn"), "toggle-source", tint: source.enabled ? Theme.accent : nil) { store.setEnabled(source, !source.enabled) }
                round("trash", store.t("delete"), "delete-source") { deleting = source }.disabled(store.loading)
            }
        }
        .padding(16).glass(26)
        .overlay(RoundedRectangle(cornerRadius: 26, style: .continuous).stroke(active ? VizoStyle.cyan : .clear, lineWidth: 1.5))
        .shadow(color: active ? VizoStyle.cyan.opacity(0.35) : .clear, radius: 9)
    }

    private func badge(_ text: String, _ color: Color) -> some View {
        Text(text).font(Onest.caption2B).foregroundStyle(color == .secondary ? store.palette.secondary : color)
            .padding(.horizontal, 9).padding(.vertical, 5).background(color.opacity(0.18), in: RoundedRectangle(cornerRadius: 8))
    }

    private func round(_ symbol: String, _ label: String, _ id: String, tint: Color? = nil, action: @escaping () -> Void) -> some View {
        Button(action: action) { Image(systemName: symbol).font(.system(size: 16, weight: .medium)).foregroundStyle(tint ?? store.palette.text).frame(width: 42, height: 42).glass(21) }
            .buttonStyle(.plain).accessibilityLabel(label).accessibilityIdentifier(id)
    }

    static func stamp(_ time: Double) -> String { Date(timeIntervalSince1970: time).shown(date: .numeric, time: .shortened) }
}

/// Добавить или изменить плейлист. Ссылка — первой, всё остальное ниже.
struct SourceEditor: View {
    @EnvironmentObject var store: AppStore
    @State var source: SourceRecord
    var onClose: () -> Void
    @State private var status: String?
    @State private var copied = false
    @State private var choosing = false
    @State private var importing = false
    @State private var scanning = false
    @State private var open = true
    @State private var fresh = true
    @State private var shared = false
    @State private var guides = [""]
    @State private var clearing = false
    @State private var signing = false
    @Environment(\.openURL) private var openURL
    @FocusState private var typing: Bool

    private func optional(_ key: WritableKeyPath<SourceRecord, String?>, _ fallback: String = "") -> Binding<String> {
        Binding(get: { source[keyPath: key] ?? fallback }, set: { source[keyPath: key] = $0 })
    }

    private func back() { if fresh && !choosing { choosing = true; status = nil } else { onClose() } }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    if fresh && store.guestFull {
                        limit
                    } else if choosing {
                        kindCard("m3u", "byFile", "square.stack", store.palette.accent)
                        kindCard("xtream", "byServer", "lock.fill", store.palette.accent)
                        kindCard("stalker", "byPortal", "tv", .pink)
                    } else { form }
                }
                .padding(16).frame(maxWidth: 680, alignment: .leading).frame(maxWidth: .infinity)
            }
            .scrollDismissesKeyboard(.interactively)
            .foregroundStyle(store.palette.text)
            .background(CanvasBackground())
            .safeAreaInset(edge: .bottom) { if !choosing && !(fresh && store.guestFull) { actions } }
            .safeAreaInset(edge: .top) {
                if let status {
                    Text(status).font(Onest.subheadline).foregroundStyle(status == "OK" ? Color.green : Color.red)
                        .padding(10).frame(maxWidth: .infinity).background(.regularMaterial)
                        .accessibilityIdentifier(status == "OK" ? "source-verified" : "source-error")
                }
            }
            .backSwipe { back() }
            .navigationTitle(choosing ? store.t("hub_add") : fresh ? store.t(source.kind) : store.t("edit")).navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .navigationBarLeading) {
                    Button { back() } label: { GlassIcon(symbol: "arrow.left", size: 38) }
                        .accessibilityLabel(store.t("cancel")).accessibilityIdentifier("source-cancel")
                }
            }
            .sheet(isPresented: $signing) { NavigationStack { SignInView() }.environmentObject(store).environmentObject(store.account) }
            .sheet(isPresented: $scanning) {
                QrScan { text in
                    if let server = QrScan.xtream(text), fresh { source.kind = "xtream"; source.url = server.server; source.login = server.login; source.password = server.password }
                    else { source.url = text }
                }.environmentObject(store)
            }
            .onAppear(perform: prepare)
            .onChange(of: source.connection) { _ in status = nil; store.clearVerification() }
            .fileImporter(isPresented: $importing, allowedContentTypes: [.item]) { result in if case .success(let url) = result { take(url) } }
        }
    }

    private func prepare() {
        fresh = !store.sources.contains { $0.id == source.id }
        choosing = fresh && source.url.isEmpty
        shared = source.shared
        open = fresh || store.activeSourceID == source.id
        guides = source.epgUrls.isEmpty ? [""] : source.epgUrls
    }

    /// Без регистрации два источника: дальше предлагаем аккаунт.
    private var limit: some View {
        VStack(alignment: .leading, spacing: 14) {
            Text(store.t("src_guest_two")).font(Onest.headline)
            Button(store.t("guest_site")) { if let url = URL(string: YaiRoutes.site) { openURL(url) } }
                .buttonStyle(GlassChip()).accessibilityIdentifier("guest-site")
            Button(store.t("guest_account")) { signing = true }.buttonStyle(GlassChip()).accessibilityIdentifier("guest-signin")
        }.padding(16).frame(maxWidth: .infinity, alignment: .leading).glass(24)
    }

    // MARK: Поля

    @ViewBuilder private var form: some View {
        if fresh {
            Picker(store.t("sources"), selection: $source.kind) {
                Text(store.t("m3u")).tag("m3u")
                Text(store.t("xtream")).tag("xtream")
                Text(store.t("stalker")).tag("stalker")
            }.pickerStyle(.segmented).accessibilityIdentifier("source-kind")
        }
        if source.url.hasPrefix("/") {
            HStack {
                Label(store.t("file"), systemImage: "doc").font(Onest.body)
                Spacer()
                Button(store.t("url")) { source.url = "" }.buttonStyle(GlassChip())
            }.padding(14).glass(20)
        } else {
            Button { scanning = true } label: { Label(store.t("qr_scan"), systemImage: "qrcode.viewfinder") }.buttonStyle(GlassChip()).accessibilityIdentifier("source-qr")
            field(source.kind == "m3u" ? "library_playlist_url" : source.kind == "xtream" ? "library_server" : "library_portal", $source.url, id: "source-url")
                .keyboardType(.URL).focused($typing)
        }
        if source.kind == "m3u" {
            Button { importing = true } label: { Label(store.t("library_choose_file"), systemImage: "folder") }.buttonStyle(GlassChip()).accessibilityIdentifier("source-file")
        }
        if source.kind == "xtream" {
            field("library_login", $source.login, id: "source-login")
            secret("library_password", $source.password)
        }
        if source.kind == "stalker" { portalFields }
        field("src_name", $source.name, id: "source-name", address: false)
        sections
    }

    private func field(_ title: String, _ value: Binding<String>, id: String, address: Bool = true) -> some View {
        TextField("", text: value, prompt: Text(store.t(title)).foregroundColor(store.palette.secondary))
            .font(Onest.body).textInputAutocapitalization(address ? .never : .sentences).autocorrectionDisabled().privacySensitive(address)
            .padding(.horizontal, 16).frame(minHeight: 54).glass(20)
            .accessibilityLabel(store.t(title)).accessibilityIdentifier(id)
    }

    private func secret(_ title: String, _ value: Binding<String>) -> some View {
        SecureField("", text: value, prompt: Text(store.t(title)).foregroundColor(store.palette.secondary))
            .font(Onest.body).padding(.horizontal, 16).frame(minHeight: 54).glass(20).accessibilityLabel(store.t(title)).accessibilityIdentifier("source-password")
    }

    @ViewBuilder private var portalFields: some View {
        field("library_mac", $source.mac, id: "source-mac")
        Text(store.t("src_mac_hint")).font(Onest.footnote).foregroundStyle(store.palette.secondary)
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 10) { macActions }.fixedSize()
            VStack(alignment: .leading, spacing: 10) { macActions }
        }.onChange(of: source.mac) { _ in copied = false }
        field("src_login", $source.login, id: "source-login")
        secret("src_password", $source.password)
        group("src_device") {
            Text(store.t("src_device_hint")).font(Onest.footnote).foregroundStyle(store.palette.secondary)
            ViewThatFits(in: .horizontal) {
                HStack(spacing: 10) { deviceActions }.fixedSize()
                VStack(alignment: .leading, spacing: 10) { deviceActions }
            }
            field("library_serial", $source.serial, id: "source-serial")
            field("src_device_id", optional(\.deviceId), id: "source-device")
            field("src_device_id2", optional(\.deviceId2), id: "source-device2")
            field("src_signature", optional(\.signature), id: "source-signature")
            choice("src_model", CoreBridge.shared.models.map { ($0, $0) }, $source.model)
            choice("serverZone", [("", store.t("auto"))] + TimeZone.knownTimeZoneIdentifiers.map { ($0, $0) }, optional(\.timezone))
        }
    }

    @ViewBuilder private var macActions: some View {
        Button { source.mac = store.steadyMac(source) } label: {
            Label(store.t("src_mac_safe"), systemImage: "lock.fill").font(Onest.subheadlineB).foregroundStyle(Theme.onAccent)
                .padding(.horizontal, 16).frame(minHeight: 46).background(spectrum, in: Capsule())
        }.buttonStyle(.plain).accessibilityIdentifier("generate-mac")
        Button { source.mac = PinHash.randomMac() } label: { Label(store.t("library_generate_mac"), systemImage: "arrow.clockwise") }
            .buttonStyle(GlassChip()).accessibilityIdentifier("random-mac")
        Button {
            UIPasteboard.general.setItems([[UTType.plainText.identifier: source.mac]], options: [.localOnly: true, .expirationDate: Date().addingTimeInterval(120)])
            copied = true
        } label: { Label(store.t(copied ? "src_mac_copied" : "src_mac_copy"), systemImage: copied ? "checkmark" : "doc.on.doc") }
            .buttonStyle(GlassChip()).disabled(source.mac.isEmpty).accessibilityIdentifier("copy-mac")
    }

    @ViewBuilder private var deviceActions: some View {
        Button {
            let mac = CoreBridge.shared.normalizeMac(mac: source.mac.isEmpty ? store.steadyMac(source) : source.mac)
            let made = CoreBridge.shared.deviceFor(mac: mac)
            guard made.count == 4 else { status = store.t("src_error_mac"); return }
            source.mac = mac
            source.serial = made[0]
            source.deviceId = made[1]
            source.deviceId2 = made[2]
            source.signature = made[3]
        } label: { Label(store.t("src_device_match"), systemImage: "checkmark") }.accessibilityIdentifier("device-match").buttonStyle(GlassChip())
        Button {
            source.deviceId = CoreBridge.shared.deviceId(seed: UUID().uuidString)
            source.deviceId2 = CoreBridge.shared.deviceId(seed: UUID().uuidString)
        } label: { Label(store.t("src_device_random"), systemImage: "arrow.clockwise") }.buttonStyle(GlassChip())
        Button { source.serial = ""; source.deviceId = nil; source.deviceId2 = nil; source.signature = nil } label: { Label(store.t("src_device_clear"), systemImage: "trash") }.buttonStyle(GlassChip())
    }

    // MARK: Остальное

    @ViewBuilder private var sections: some View {
        group("src_guide") {
            Text(store.t("src_guide_hint")).font(Onest.footnote).foregroundStyle(store.palette.secondary)
            ForEach(guides.indices, id: \.self) { i in
                field("url", Binding(get: { guides.indices.contains(i) ? guides[i] : "" }, set: { if guides.indices.contains(i) { guides[i] = $0; keepGuides() } }), id: i == 0 ? "source-epg" : "source-epg-\(i)")
            }
            if guides.count < 6 { Button { guides.append("") } label: { Label(store.t("src_guide_add"), systemImage: "plus") }.buttonStyle(GlassChip()) }
        }
        group("phone_w_refresh") {
            choice("phone_w_refresh", [("auto", "phone_w_r_auto"), ("off", "phone_w_off"), ("launch", "phone_w_r_launch"), ("h6", "phone_w_r_6"),
                ("h12", "phone_w_r_12"), ("d3", "phone_w_r_3"), ("d7", "phone_w_r_7")].map { ($0.0, store.t($0.1)) }, optional(\.refreshEvery, "auto"), id: "source-refresh")
            let modes = [("now", store.t("phone_w_now")), ("later", store.t("phone_w_later")), ("off", store.t("phone_w_off"))]
            choice("phone_w_live", modes, optional(\.loadLive, "now"), id: "source-load-live")
            choice("phone_w_movies", modes, optional(\.loadMovies, "now"), id: "source-load-movies")
            choice("phone_w_series", modes, optional(\.loadSeries, "now"), id: "source-load-series")
        }
        group("phone_w_more") {
            if store.currentProfile != nil {
                Toggle(store.t("phone_w_make_default"), isOn: $open).accessibilityIdentifier("source-default")
                choice("src_share", [("here", store.t("onlyHere")), ("all", store.t("everyone"))], Binding(get: { shared ? "all" : "here" }, set: { shared = $0 == "all" }), id: "source-share")
                Text(store.t("src_share_hint")).font(Onest.footnote).foregroundStyle(store.palette.secondary)
            }
            Toggle(store.t("enabled"), isOn: $source.enabled)
            Toggle(store.t("skipAdult"), isOn: Binding(get: { source.skipAdult == true }, set: { source.skipAdult = $0 }))
            if source.kind == "xtream" { choice("streamFormat", [("ts", "MPEG-TS"), ("m3u8", "HLS")], optional(\.liveFormat, "ts")) }
            if source.kind != "stalker" { field("src_agent", optional(\.agent), id: "source-agent") }
        }.tint(Theme.accent)
    }

    private func keepGuides() { source.epgUrls = guides.map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty } }

    private func group<Content: View>(_ title: String, @ViewBuilder content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(store.t(title).uppercased()).font(Onest.captionB).tracking(1).foregroundStyle(VizoStyle.mint)
            content()
        }.font(Onest.body).padding(16).frame(maxWidth: .infinity, alignment: .leading).glass(24)
    }

    private func choice(_ title: String, _ options: [(String, String)], _ value: Binding<String>, id: String? = nil) -> some View {
        HStack {
            Text(store.t(title)).font(Onest.subheadline)
            Spacer()
            Picker(store.t(title), selection: value) { ForEach(options, id: \.0) { Text($0.1).tag($0.0) } }
                .labelsHidden().tint(VizoStyle.mint).accessibilityIdentifier(id ?? title)
        }.frame(minHeight: 40)
    }

    private func kindCard(_ kind: String, _ detail: String, _ icon: String, _ color: Color) -> some View {
        Button { source.kind = kind; choosing = false } label: {
            HStack(spacing: 14) {
                Image(systemName: icon).foregroundStyle(.white).font(.system(size: 21)).frame(width: 52, height: 52)
                    .background(color.gradient, in: RoundedRectangle(cornerRadius: 15, style: .continuous))
                VStack(alignment: .leading, spacing: 3) {
                    Text(store.t(kind)).font(Onest.headline)
                    Text(store.t(detail)).font(Onest.footnote).foregroundStyle(store.palette.secondary)
                }.multilineTextAlignment(.leading)
                Spacer()
                Image(systemName: "chevron.right").foregroundStyle(store.palette.secondary)
            }.padding(14).glass(24).contentShape(Rectangle())
        }.buttonStyle(.plain).accessibilityIdentifier("choose-" + kind)
    }

    // MARK: Кнопки

    private var actions: some View {
        VStack(spacing: 10) {
            if !store.checkedGroups.isEmpty {
                NavigationLink { GroupSelection(source: $source) } label: { Text(store.t("sourceGroups") + " · " + String(store.checkedGroups.count - (source.excludedGroups ?? []).count)) }
                    .buttonStyle(GlassChip()).accessibilityIdentifier("source-groups")
            }
            HStack(spacing: 12) {
                if store.loading { ProgressView() }
                Button(store.t("check")) {
                    typing = false
                    status = nil
                    Task {
                        let candidate = source
                        let result = await store.checkAndSave(candidate, checkOnly: true)
                        if candidate.connection == source.connection { status = result ?? "OK" }
                    }
                }.buttonStyle(GlassChip()).accessibilityIdentifier("source-check")
                Button(store.t("save")) {
                    typing = false
                    source.profileId = shared ? SourceRecord.everyone : (store.currentProfile?.id ?? source.profileId)
                    Task {
                        status = await store.checkAndSave(source, open: open)
                        if status == nil { onClose() }
                    }
                }
                .font(Onest.headline).foregroundStyle(Theme.onAccent).padding(.horizontal, 24).frame(minHeight: 46).background(spectrum, in: Capsule())
                .accessibilityIdentifier("source-save")
            }.disabled(store.loading || source.url.trimmingCharacters(in: .whitespaces).isEmpty)
        }
        .padding(.vertical, 9).frame(maxWidth: .infinity).background(.ultraThinMaterial)
    }

    private func take(_ url: URL) {
        Task {
            do {
                source.url = try await Task.detached {
                    let accessed = url.startAccessingSecurityScopedResource()
                    defer { if accessed { url.stopAccessingSecurityScopedResource() } }
                    let dir = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0].appendingPathComponent("imports", isDirectory: true)
                    try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
                    let copy = dir.appendingPathComponent(UUID().uuidString).appendingPathExtension(url.pathExtension)
                    try FileManager.default.copyItem(at: url, to: copy)
                    return copy.path
                }.value
                if source.name.isEmpty { source.name = url.deletingPathExtension().lastPathComponent }
            } catch { status = store.t("library_error_file") }
        }
    }
}

private struct GroupSelection: View {
    @EnvironmentObject var store: AppStore
    @Binding var source: SourceRecord
    @State private var query = ""
    var body: some View {
        List(store.checkedGroups.filter { $0.matchesQuery(query) }, id: \.self) { name in
            Toggle(store.groupName(name), isOn: Binding(get: { !(source.excludedGroups ?? []).contains(name) }, set: { on in
                var excluded = Set(source.excludedGroups ?? [])
                if on { excluded.remove(name) } else { excluded.insert(name) }
                source.excludedGroups = excluded.sorted()
            }))
            .listRowBackground(Color.clear)
        }
        .scrollContentBackground(.hidden).background(CanvasBackground())
        .searchable(text: $query).navigationTitle(store.t("sourceGroups"))
    }
}

// MARK: Профиль

/// Профили, их плейлисты и порталы на одном экране.
struct ProfileHub: View {
    @EnvironmentObject var store: AppStore
    @State private var editing: Profile?
    @State private var adding = false
    @State private var source: SourceRecord?
    @State private var asking: Profile?
    @State private var pin = ""

    private var visible: [Profile] { store.profiles.filter { !$0.guest && !store.hiddenProfileIDs.contains($0.id) } + store.profiles.filter(\.guest) }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                if let profile = store.currentProfile {
                    Text(store.profileLabel(profile)).font(Onest.headline).foregroundStyle(VizoStyle.mint)
                    title(store.t("profiles"))
                    FlowLayout(spacing: 10) {
                        ForEach(visible) { item in pill(item) }
                        Button { adding = true } label: { Label(store.t("profile_new"), systemImage: "plus").font(Onest.subheadlineB).padding(.horizontal, 18).frame(height: 50).glass(25) }.accessibilityIdentifier("hub-new-profile")
                    }
                    title(store.t("profile_playlists", store.profileLabel(profile)))
                    if profile.guest { Text(store.t("w_guest_hint")).font(Onest.footnote).foregroundStyle(store.palette.secondary) }
                    FlowLayout(spacing: 10) {
                        ForEach(store.sourcesForCurrent().filter(\.enabled)) { item in
                            let active = item.id == store.activeSourceID
                            card(item.name, [store.t(item.kind), active ? store.t("x_active") : nil].compactMap { $0 }.joined(separator: " · "), item.kind == "stalker" ? "tv" : item.kind == "xtream" ? "lock.fill" : "square.stack", active) {
                                if !active { store.activate(item) }
                            }
                        }
                        card(store.t("hub_add"), "M3U · Xtream · Stalker", "plus", false) { source = .blank(profile: profile.id) }.accessibilityIdentifier("hub-add")
                    }
                    FlowLayout(spacing: 10) {
                        if let active = store.activeSource, !active.isDemo { action("w_edit_link", "pencil") { source = active } }
                        NavigationLink { SourcesView() } label: { chip("w_all_playlists", "list.bullet") }.accessibilityIdentifier("hub-all")
                        if !profile.guest { action("profile_edit", "face.smiling") { editing = profile }.accessibilityIdentifier("profile-edit") }
                        if profile.serverID != nil && profile.main != true {
                            NavigationLink { PicksView(profile: profile) } label: { chip("acc_picks", "square.stack.badge.plus") }.accessibilityIdentifier("hub-picks")
                        }
                    }
                }
            }.buttonStyle(.plain).padding(16).frame(maxWidth: 720, alignment: .leading).frame(maxWidth: .infinity)
        }
        .foregroundStyle(store.palette.text)
        .background(CanvasBackground())
        .navigationTitle(store.t("profile_own")).navigationBarTitleDisplayMode(.inline)
        .sheet(item: $editing) { item in NavigationStack { ProfileEditor(profile: item) }.environmentObject(store) }
        .sheet(isPresented: $adding) { NavigationStack { ProfileEditor(profile: nil) }.environmentObject(store) }
        .fullScreenCover(item: $source, onDismiss: { store.clearVerification() }) { item in SourceEditor(source: item) { source = nil }.environmentObject(store) }
        .alert(store.t("pin"), isPresented: Binding(get: { asking != nil }, set: { if !$0 { asking = nil } })) {
            SecureField(store.t("pin"), text: $pin)
            Button(store.t("check")) {
                if let item = asking { if store.pinMatches(item, pin) { store.select(item) } else { store.errorText = store.t("pinRejected") } }
                pin = ""
                asking = nil
            }
            Button(store.t("cancel"), role: .cancel) { pin = ""; asking = nil }
        }
    }

    private func title(_ text: String) -> some View { Text(text).font(Onest.title3B).padding(.top, 4) }

    private func pill(_ item: Profile) -> some View {
        let active = item.id == store.currentProfile?.id
        return Button {
            guard !active else { return }
            if (item.pin ?? "").isEmpty { store.select(item) } else { asking = item }
        } label: {
            HStack(spacing: 10) { ProfileAvatar(profile: item, size: 32); Text(store.profileLabel(item)).font(Onest.subheadlineB).foregroundStyle(active ? Theme.accent : store.palette.text) }
                .padding(.leading, 9).padding(.trailing, 18).frame(height: 50)
                .background { if active { Capsule().fill(Theme.accent.opacity(0.26)) } }.glass(25)
        }.accessibilityIdentifier("hub-" + item.id).accessibilityAddTraits(active ? .isSelected : [])
    }

    private func card(_ name: String, _ detail: String, _ symbol: String, _ active: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 12) {
                Image(systemName: symbol).font(.system(size: 18, weight: .medium)).foregroundStyle(.white).frame(width: 44, height: 44)
                    .background((active ? Theme.accent : Theme.accent).gradient, in: RoundedRectangle(cornerRadius: 13, style: .continuous))
                VStack(alignment: .leading, spacing: 3) {
                    Text(name).font(Onest.subheadlineB).lineLimit(1)
                    Text(detail).font(Onest.caption).foregroundStyle(active ? VizoStyle.mint : store.palette.secondary).lineLimit(1)
                }
            }.padding(13).frame(minWidth: 180, minHeight: 74, alignment: .leading).glass(26)
                .overlay(RoundedRectangle(cornerRadius: 26, style: .continuous).stroke(active ? VizoStyle.cyan : .clear, lineWidth: 1.5))
        }
    }

    private func chip(_ title: String, _ symbol: String) -> some View {
        Label(store.t(title), systemImage: symbol).font(Onest.subheadlineB).padding(.horizontal, 18).frame(height: 48).glass(24)
    }
    private func action(_ title: String, _ symbol: String, run: @escaping () -> Void) -> some View { Button(action: run) { chip(title, symbol) } }
}

struct ProfileEditor: View {
    @EnvironmentObject var store: AppStore
    @Environment(\.dismiss) private var dismiss
    let profile: Profile?
    @State private var name = ""
    @State private var pin = ""
    @State private var replacement = ""
    @State private var remove = false
    @State private var invalid = false
    @State private var color = 0
    @State private var glyph = 0
    @State private var deleting = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                HStack(spacing: 16) {
                    ProfileAvatar(profile: nil, size: 76, color: color + glyph * 100, letter: name)
                    TextField("", text: $name, prompt: Text(store.t("name")).foregroundColor(store.palette.secondary)).font(Onest.body)
                        .padding(.horizontal, 16).frame(minHeight: 54).glass(20).accessibilityLabel(store.t("name")).accessibilityIdentifier("new-profile-name")
                }
                Text(store.t("library_avatar")).font(Onest.subheadlineB)
                FlowLayout(spacing: 8) { ForEach(ProfileAvatar.pairs.indices, id: \.self) { i in disc(i + glyph * 100, i == color, store.t("library_avatar") + " \(i + 1)") { color = i } } }
                FlowLayout(spacing: 8) { ForEach(ProfileAvatar.glyphs.indices, id: \.self) { i in disc(color + i * 100, i == glyph, store.t("w_avatar") + " \(i + 1)") { glyph = i } } }
                if let profile, !(profile.pin ?? "").isEmpty {
                    secure("currentPin", $pin, "profile-current-pin")
                    Toggle(store.t("pinRemove"), isOn: $remove).tint(Theme.accent).font(Onest.body)
                }
                if !remove { secure(profile == nil ? "pin" : "pinNew", $replacement, "new-profile-pin") }
                if invalid { Text(store.t("pinRejected")).font(Onest.footnote).foregroundStyle(.red) }
                HStack(spacing: 12) {
                    Button(store.t("save"), action: save).font(Onest.headline).foregroundStyle(Theme.onAccent).padding(.horizontal, 24).frame(minHeight: 48)
                        .background(spectrum, in: Capsule()).disabled(name.trimmingCharacters(in: .whitespaces).isEmpty)
                        .accessibilityIdentifier(profile == nil ? "add-profile" : "profile-save")
                    // Основной профиль не удаляется.
                    if let profile, profile.id != Profile.home {
                        Button(role: .destructive) { deleting = true } label: { Label(store.t("delete"), systemImage: "trash") }.buttonStyle(GlassChip()).accessibilityIdentifier("profile-delete")
                    }
                }.buttonStyle(.plain)
            }.padding(20)
        }
        .foregroundStyle(store.palette.text)
        .background(CanvasBackground())
        .navigationTitle(store.t(profile == nil ? "profile_new" : "profile_edit")).navigationBarTitleDisplayMode(.inline)
        .toolbar { Button(store.t("cancel")) { dismiss() } }
        .confirmationDialog(store.t("library_delete_profile"), isPresented: $deleting, titleVisibility: .visible) {
            Button(store.t("delete"), role: .destructive) {
                guard let profile else { return }
                if store.deleteProfile(profile, pin: pin) { dismiss() } else { invalid = true; pin = "" }
            }
        }
        .onAppear {
            guard let profile else { return }
            name = store.profileLabel(profile)
            color = (profile.color ?? 0) % 100
            glyph = (profile.color ?? 0) / 100
        }
    }

    private func secure(_ title: String, _ value: Binding<String>, _ id: String) -> some View {
        SecureField("", text: value, prompt: Text(store.t(title)).foregroundColor(store.palette.secondary)).font(Onest.body)
            // PIN — не пароль: iOS не должна предлагать его сохранить.
            .textContentType(.oneTimeCode).keyboardType(.numberPad)
            .padding(.horizontal, 16).frame(minHeight: 54).glass(20).accessibilityLabel(store.t(title)).accessibilityIdentifier(id)
    }

    private func disc(_ code: Int, _ active: Bool, _ label: String, choose: @escaping () -> Void) -> some View {
        Button(action: choose) {
            ProfileAvatar(profile: nil, size: 40, color: code, letter: name).padding(5).overlay(Circle().stroke(active ? VizoStyle.cyan : .clear, lineWidth: 2))
        }.buttonStyle(.plain).accessibilityLabel(label).accessibilityAddTraits(active ? .isSelected : [])
    }

    private func save() {
        guard let profile else {
            store.addProfile(name: name.trimmingCharacters(in: .whitespaces), pin: replacement, color: color + glyph * 100)
            dismiss()
            return
        }
        if store.editProfile(profile, current: pin, name: name, replacement: replacement, remove: remove, color: color + glyph * 100) { dismiss() }
        else { invalid = true; pin = "" }
    }
}

/// Кнопки в ряд с переносом на следующую строку.
struct FlowLayout: Layout {
    var spacing: CGFloat = 10

    private func rows(_ width: CGFloat, _ views: Subviews) -> [(CGSize, [(Int, CGPoint, CGSize)])] {
        var rows: [(CGSize, [(Int, CGPoint, CGSize)])] = []
        var line: [(Int, CGPoint, CGSize)] = [], x: CGFloat = 0, height: CGFloat = 0
        for (i, view) in views.enumerated() {
            var size = view.sizeThatFits(.unspecified)
            if size.width > width { size = view.sizeThatFits(ProposedViewSize(width: width, height: nil)) }
            if x > 0 && x + size.width > width { rows.append((CGSize(width: x - spacing, height: height), line)); line = []; x = 0; height = 0 }
            line.append((i, CGPoint(x: x, y: 0), size))
            x += size.width + spacing
            height = max(height, size.height)
        }
        if !line.isEmpty { rows.append((CGSize(width: x - spacing, height: height), line)) }
        return rows
    }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let all = rows(proposal.width ?? .infinity, subviews)
        return CGSize(width: all.map(\.0.width).max() ?? 0, height: all.map(\.0.height).reduce(0, +) + spacing * CGFloat(max(0, all.count - 1)))
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        var y = bounds.minY
        for row in rows(bounds.width, subviews) {
            for (i, point, size) in row.1 {
                subviews[i].place(at: CGPoint(x: bounds.minX + point.x, y: y + (row.0.height - size.height) / 2), proposal: ProposedViewSize(size))
            }
            y += row.0.height + spacing
        }
    }
}
