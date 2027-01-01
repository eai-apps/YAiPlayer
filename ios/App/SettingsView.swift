// Copyright (C) 2026 YAi. All rights reserved.
import SwiftUI
import UniformTypeIdentifiers

struct SettingsView: View {
    @EnvironmentObject var store: AppStore
    @Environment(\.dismiss) private var dismiss
    @AppStorage("reconnectCount") private var reconnectCount = 2
    @AppStorage("preferredAudio") private var preferredAudio = "auto"
    @AppStorage("preferredSubs") private var preferredSubs = "auto"
    @AppStorage("engine") private var engine = "auto"
    @State private var currentPin = ""
    @State private var newPin = ""
    @AppStorage("autoSleep") private var autoSleep = 0
    @AppStorage("remindBefore") private var remindBefore = 0
    @AppStorage("refreshLaunch") private var refreshLaunch = true
    @AppStorage("stretchSd") private var stretchSd = false
    @State private var clearing = false
    @AppStorage("noPreview") private var noPreview = false
    @AppStorage("archiveOffset") private var archiveOffset = 0
    @State private var importing = false
    @State private var importMessage = ""
    @State private var exportURL: URL?

    @Environment(\.horizontalSizeClass) private var width
    @State private var query = ""
    @AppStorage("vizoRows") private var rows = false
    @AppStorage("vizoBorder") private var borders = true
    @AppStorage("vizoArt") private var art = true
    @AppStorage("vizoGroups") private var groups = true
    @AppStorage("tiles") private var tiles = false
    @AppStorage("startLive") private var startLive = false
    @AppStorage("reduceMotion") private var reduceMotion = false
    @AppStorage("largerText") private var largerText = false
    private let items = [
        ("quick", "bolt"), ("start", "person.2"), ("sources", "square.stack"), ("guide", "calendar"),
        ("theme", "paintpalette"), ("layout", "rectangle.grid.2x2"), ("own_list", "arrow.up.arrow.down"), ("titles", "film"), ("player", "play.circle"),
        ("audio", "headphones"), ("parental", "lock"), ("language", "globe"), ("remote", "appletvremote.gen4"),
        ("local", "arrow.down.circle"), ("export", "externaldrive"), ("net", "network"), ("log", "text.alignleft"), ("about", "info.circle"),
    ]
    @EnvironmentObject var account: Account
    @State private var sent = ""
    @State private var problemText = ""
    @State private var update = ""
    @AppStorage("homeRows") private var homeRows = false
    @AppStorage("showSport") private var showSport = false
    @AppStorage("systemFont") private var systemFont = false
    @AppStorage("subSize") private var subSize = 100
    @AppStorage("subColor") private var subColor = "white"
    @AppStorage("subBack") private var subBack = false

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 12) {
                    if store.mode == "lite" {
                        Picker(store.t("appMode"), selection: $store.mode) {
                            Text(store.t("full")).tag("full")
                            Text(store.t("lite")).tag("lite")
                        }.pickerStyle(.segmented).padding(10).glass().accessibilityIdentifier("lite-mode")
                    }
                    TextField(store.t("search"), text: $query).padding(14).glass().accessibilityIdentifier("settings-search")
                    NavigationLink { if account.session == nil { SignInView() } else { AccountView() } } label: {
                        GlassRow(symbol: "person.crop.circle", title: account.session == nil ? store.t("acc_title") : store.t("acc_yours"), value: account.session?.login)
                    }.buttonStyle(.plain).accessibilityIdentifier("settings-account")
                    if let profile = store.currentProfile {
                        NavigationLink { ProfileHub() } label: {
                            HStack {
                                ProfileAvatar(profile: profile, size: 50)
                                VStack(alignment: .leading) {
                                    Text(store.profileLabel(profile)).font(Onest.headline)
                                    Text(store.t("profiles")).font(Onest.caption)
                                }
                                Spacer()
                                Image(systemName: "chevron.right")
                            }.padding(14).glass()
                        }.buttonStyle(.plain).accessibilityIdentifier("settings-hub")
                    }
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: store.mode == "lite" ? 280 : 148), spacing: 10)], spacing: 12) {
                        ForEach(items.indices, id: \.self) { i in
                            let item = items[i]
                            if (store.t(item.0) + " " + store.t("about_" + item.0)).matchesQuery(query) && (store.currentProfile != nil || !["sources","export","parental","guide"].contains(item.0)) { tile(item.0, item.1, i) }
                        }
                    }
                }.padding()
            }
            .background(CanvasBackground())
            .navigationBarTitleDisplayMode(.inline)
            .backSwipe { dismiss() }
            .toolbar {
                ToolbarItem(placement: .navigationBarLeading) {
                    Text(store.t("settings")).font(Onest.titleB).accessibilityAddTraits(.isHeader)
                }
                ToolbarItem(placement: .navigationBarTrailing) {
                    Button { dismiss() } label: { Image(systemName: "xmark").frame(width: 40,height: 40).glass(22) }
                        .accessibilityLabel(store.t("cancel")).accessibilityIdentifier("settings-close")
                }
            }
        }
        .safeAreaInset(edge: .bottom,spacing: 0) {
            if width == .compact && store.currentProfile != nil {
                PhoneTabs(tab: "settings") { selected in
                    store.requestedTab = selected
                    dismiss()
                }
            }
        }
        .onDisappear { store.persistSettings() }
        .fileImporter(isPresented: $importing, allowedContentTypes: [.json]) { result in
            if case .success(let url) = result {
                let scoped = url.startAccessingSecurityScopedResource()
                defer { if scoped { url.stopAccessingSecurityScopedResource() } }
                if let data = try? Data(contentsOf: url) { importMessage = store.importSources(data) } else { importMessage = store.t("fileError") }
            }
        }
    }

    private func tile(_ key: String, _ symbol: String, _ index: Int) -> some View {
        NavigationLink { page(key) } label: {
            VStack(alignment: .leading, spacing: 8) {
                Image(systemName: symbol).font(.system(size: 19, weight: .regular)).foregroundStyle(store.palette.accent)
                Text(store.t(key)).font(Onest.subheadlineB).multilineTextAlignment(.leading)
                Text(store.t("about_" + key)).font(Onest.caption).foregroundStyle(store.palette.secondary).multilineTextAlignment(.leading).lineLimit(3)
                Spacer(minLength: 0)
            }.padding(14).frame(maxWidth: .infinity, minHeight: 112, alignment: .leading).glass(20)
        }.buttonStyle(.plain).accessibilityElement(children: .ignore).accessibilityLabel(store.t(key)).accessibilityAddTraits(.isButton).accessibilityIdentifier("settings-" + key)
    }

    @ViewBuilder private func page(_ key: String) -> some View {
        switch key {
        case "sources": SourcesView()
        case "remote": RemoteView()
        case "own_list": OwnList()
        case "local": LocalFilesView()
        default:
            Form {
                Group {
                switch key {
                case "quick":
                    Picker(store.t("appMode"), selection: $store.mode) {
                        Text(store.t("full")).tag("full")
                        Text(store.t("lite")).tag("lite")
                    }.pickerStyle(.segmented).accessibilityIdentifier("quick-mode")
                    launchOptions
                    settingSwitch("show_sport", "sportscourt.fill", store.palette.accent, $showSport)
                    settingSwitch("startLive", "play.rectangle.fill", store.palette.accent, $startLive)
                    settingSwitch("reduceMotion", "bolt.fill", Theme.accent, $reduceMotion)
                    settingSwitch("preview", "tv.fill", store.palette.accent, Binding(get: { !noPreview }, set: { noPreview = !$0 }))
                case "layout":
                    if store.shell != "classic" {
                        Toggle(store.t("vizoRows"), isOn: $rows)
                        Toggle(store.t("vizoBorder"), isOn: $borders)
                        Toggle(store.t("vizoArt"), isOn: $art)
                        Toggle(store.t("vizoGroups"), isOn: $groups)
                    } else { Toggle(store.t("tile"), isOn: $tiles); Toggle(store.t("home_rows"), isOn: $homeRows) }
                    Toggle(store.t("textSize"), isOn: $largerText)
                case "titles": TitleSettings()
                case "net": NetworkPage()
                case "audio": EqualizerPanel()
                case "player": playerPage
                case "language": languagePage
                case "theme": themePage
                case "guide": guidePage
                case "parental": parentalPage
                case "export": exportPage
                case "log": logPage
                case "about": aboutPage
                case "start": startPage
                default: EmptyView()
                }
                }.font(Onest.body).listRowBackground(GlassSurface(radius: 15).padding(.vertical,2)).listRowSeparator(.hidden)
            }
            .scrollContentBackground(.hidden)
            .background(CanvasBackground())
            .navigationTitle(store.t(key)).navigationBarTitleDisplayMode(.large)
            .onDisappear { store.persistSettings(); currentPin = ""; newPin = "" }
        }
    }

    private func settingSwitch(_ key: String, _ symbol: String, _ color: Color, _ binding: Binding<Bool>) -> some View {
        Toggle(isOn: binding) {
            HStack(spacing: 12) {
                Image(systemName: symbol).font(Onest.subheadline).foregroundStyle(Theme.onAccent)
                    .frame(width: 32, height: 32).background(color.gradient, in: RoundedRectangle(cornerRadius: 10))
                VStack(alignment: .leading, spacing: 4) {
                    Text(store.t(key)).font(Onest.subheadlineB)
                    Text(store.t(key + "Help")).font(Onest.caption).foregroundStyle(.secondary).fixedSize(horizontal: false, vertical: true)
                }
            }.padding(.vertical, 8)
        }.tint(Theme.accent)
    }

    private var playerPage: some View {
        Section(store.t("player")) {
            Picker(store.t("player"), selection: $engine) {
                Text(store.t("auto")).tag("auto")
                Text("AVPlayer").tag("av")
                Text("VLC").tag("vlc")
            }.accessibilityIdentifier("settings-engine")
            if engine == "auto" { Text(store.t("autoEngineHelp")).font(Onest.caption).foregroundStyle(.secondary) }
            settingSwitch("preview", "tv.fill", store.palette.accent, Binding(get: { !noPreview }, set: { noPreview = !$0 })).accessibilityIdentifier("settings-preview")
            trackPreference("preferredAudio", $preferredAudio)
            trackPreference("preferredSubs", $preferredSubs)
            Picker(store.t("sub_size"), selection: $subSize) { ForEach([75, 100, 125, 150, 200], id: \.self) { Text(String($0) + " %").tag($0) } }.accessibilityIdentifier("sub-size")
            Picker(store.t("sub_color"), selection: $subColor) { ForEach(SubtitleLook.colors, id: \.0) { Text(store.t("sub_" + $0.0)).tag($0.0) } }
            Toggle(store.t("sub_back"), isOn: $subBack).tint(store.palette.accent)
            Stepper(store.t("reconnectCount") + " · " + String(reconnectCount), value: $reconnectCount, in: 0...6)
                .accessibilityIdentifier("reconnect-count")
            Text(store.t("x_retries_hint")).font(Onest.caption).foregroundStyle(store.palette.secondary)
            Toggle(isOn: $stretchSd) { caption("x_stretch_sd", store.t("x_stretch_sd_hint")) }.tint(Theme.accent).accessibilityIdentifier("settings-stretch")
            EqualizerPanel()
        }
    }

    private func trackPreference(_ key: String, _ value: Binding<String>) -> some View {
        Picker(store.t(key), selection: value) {
            Text(store.t("auto")).tag("auto")
            if key == "preferredSubs" { Text(store.t("off")).tag("off") }
            Text("Русский").tag("ru")
            Text("English").tag("en")
            Text("Deutsch").tag("de")
            Text("Українська").tag("uk")
        }.accessibilityIdentifier(key)
    }

    private var languagePage: some View {
        Section(store.t("language")) {
            Picker(store.t("language"), selection: $store.language) {
                Text("Русский").tag("ru")
                Text("English").tag("en")
                Text("Deutsch").tag("de")
                Text("Українська").tag("uk")
            }
            .accessibilityIdentifier("settings-language")
        }
    }

    private static let icons: [(String?, String, Color)] = [(nil, "icon_violet", Color(red: 0.36, green: 0.25, blue: 0.84)), ("AppIconDark", "icon_dark", Color(red: 0.02, green: 0.08, blue: 0.07)), ("AppIconAqua", "icon_aqua", Color(red: 0.09, green: 0.55, blue: 0.48))]
    @State private var icon = UIApplication.shared.alternateIconName

    private var iconRow: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(store.t("app_icon"))
            HStack(spacing: 14) {
                ForEach(Self.icons, id: \.1) { item in
                    Button { UIApplication.shared.setAlternateIconName(item.0) { _ in Task { @MainActor in icon = UIApplication.shared.alternateIconName } } } label: {
                        Image(systemName: "play.fill").font(.system(size: 22)).foregroundStyle(.white).frame(width: 56, height: 56)
                            .background(item.2, in: RoundedRectangle(cornerRadius: 13, style: .continuous))
                            .overlay(RoundedRectangle(cornerRadius: 13, style: .continuous).stroke(icon == item.0 ? store.palette.accent : store.palette.text.opacity(0.15), lineWidth: icon == item.0 ? 3 : 1))
                    }.buttonStyle(.plain).accessibilityLabel(store.t(item.1)).accessibilityAddTraits(icon == item.0 ? .isSelected : [])
                }
            }
        }.padding(.vertical, 4)
    }

    private var themePage: some View {
        Section(store.t("theme")) {
            LookSelector()
            iconRow
            Toggle(store.t("system_font"), isOn: Binding(get: { systemFont }, set: { systemFont = $0; store.objectWillChange.send() })).tint(store.palette.accent)
            ThemeSwatches().padding(.vertical, 6)
            EachLook()
            Picker(store.t("appearance"), selection: $store.appearance) {
                Text(store.t("dark")).tag("dark")
                Text(store.t("light")).tag("light")
                Text(store.t("system")).tag("system")
            }
            if store.shell != "classic" { Toggle(store.t("vizoRows"), isOn: $rows) }
            else { Toggle(store.t("tile"), isOn: $tiles) }
            Picker(store.t("appMode"), selection: $store.mode) {
                Text(store.t("full")).tag("full")
                Text(store.t("lite")).tag("lite")
            }.accessibilityIdentifier("settings-mode")
        }
    }

    private func shiftLabel(_ minutes: Int) -> String {
        minutes == 0 ? store.t("shift_none") : (minutes > 0 ? "+" : "−") + String(format: "%d:%02d", abs(minutes) / 60, abs(minutes) % 60)
    }

    private func choice<Value: Hashable>(_ title: String, _ value: Binding<Value>, _ options: [(Value, String)], hint: String = "", id: String) -> some View {
        VStack(alignment: .leading, spacing: 3) {
            Picker(store.t(title), selection: value) { ForEach(options, id: \.0) { Text($0.1).tag($0.0) } }.accessibilityIdentifier(id)
            if !hint.isEmpty { Text(hint).font(Onest.caption).foregroundStyle(store.palette.secondary).fixedSize(horizontal: false, vertical: true) }
        }.padding(.vertical, 4)
    }

    /// «7 дней» с верным окончанием на языке приложения.
    private func days(_ count: Int) -> String {
        let format = DateComponentsFormatter()
        var calendar = Calendar(identifier: .gregorian)
        calendar.locale = L10n.locale
        format.calendar = calendar
        format.unitsStyle = .full
        format.allowedUnits = [.day]
        return format.string(from: DateComponents(day: count)) ?? String(count)
    }

    @ViewBuilder private var guidePage: some View {
        Section(store.t("library_guide_update")) {
            Picker(store.t("guideMode"), selection: $store.refreshMode) {
                Text(store.t("guideManual")).tag("manual")
                Text(store.t("guideDaily")).tag("daily")
                Text(store.t("guideInterval")).tag("interval")
                Text(store.t("guideWeek")).tag("weekly")
            }.accessibilityIdentifier("guide-mode")
            if store.refreshMode == "weekly" { NavigationLink(store.t("guideWeek")) { WeekPlan() } }
            if store.refreshMode == "daily" {
                DatePicker(store.t("guideDaily"), selection: Binding(get: {
                    Calendar.current.startOfDay(for: Date()).addingTimeInterval(Double(store.refreshMinute) * 60)
                }, set: {
                    let parts = Calendar.current.dateComponents([.hour,.minute], from: $0)
                    store.refreshMinute = (parts.hour ?? 0) * 60 + (parts.minute ?? 0)
                }), displayedComponents: .hourAndMinute)
            }
            if store.refreshMode == "interval" {
                choice("x_guide_period", $store.refreshHours, Array(Set([6, 12, 24, 48, 72, 168, store.refreshHours])).sorted().map { ($0, store.t("library_every_hours", String($0))) }, id: "settings-refresh-hours")
                choice("guide_hour", $store.guideHour, (-1..<24).map { ($0, $0 < 0 ? store.t("guide_hour_any") : String(format: "%02d:00", $0)) }, hint: store.t("ios_hour_hint"), id: "settings-guide-hour")
            }
            Toggle(isOn: $refreshLaunch) { caption("refresh_launch", store.t("refresh_launch_hint")) }.tint(Theme.accent).accessibilityIdentifier("settings-refresh-launch")
            Toggle(store.t("wifi"), isOn: $store.wifiOnly).tint(Theme.accent).accessibilityIdentifier("settings-wifi")
            choice("guide_future", $store.futureDays, [1, 3, 7, 14].map { ($0, days($0)) }, hint: store.t("guide_future_hint"), id: "settings-future")
            choice("x_guide_past", $store.keepDays, [0, 7, 14].map { ($0, $0 == 0 ? store.t("guide_past_all") : days($0)) }, hint: store.t("x_guide_past_hint"), id: "settings-days")
        }
        Section(store.t("guide")) {
            if let source = store.activeSource {
                Toggle(isOn: Binding(get: { source.reserveGuide == "1" }, set: { store.setReserve(source, $0) })) { caption("reserve_title", store.t("reserve_help")) }.tint(store.palette.accent).accessibilityIdentifier("settings-reserve")
                choice("guide_shift", Binding(get: { store.guideShift(source.id) }, set: { store.setGuideShift(source.id, $0) }),
                       stride(from: -720, through: 720, by: 30).map { ($0, shiftLabel($0)) }, hint: store.t("guide_shift_hint"), id: "settings-guide-shift")
            }
            choice("archive_shift", $archiveOffset, stride(from: -720, through: 720, by: 60).map { ($0, shiftLabel($0)) }, hint: store.t("archive_shift_hint"), id: "settings-archive-shift")
            VStack(alignment: .leading, spacing: 4) {
                HStack {
                    Text(store.t("guide_size"))
                    Spacer()
                    Text(ByteCountFormatter.string(fromByteCount: store.guideSize, countStyle: .file)).foregroundStyle(VizoStyle.mint)
                }
                Text(store.t("guide_size_hint", String(store.guideCount))).font(Onest.caption).foregroundStyle(store.palette.secondary)
                if let time = store.activeSource?.guideUpdatedAt { Text(store.t("library_last_refresh", SourcesView.stamp(time))).font(Onest.caption).foregroundStyle(store.palette.secondary) }
            }.accessibilityElement(children: .combine).accessibilityIdentifier("guide-size")
            NavigationLink(store.t("guideCoverage")) { CoverageView() }.accessibilityIdentifier("guide-coverage")
            Button(store.t("refreshAll")) { Task { await store.refreshEnabled() } }.disabled(store.loading).accessibilityIdentifier("refresh-all")
            if let progress = store.refreshProgress { ProgressView(value: progress) } else if store.loading || store.guideLoading { ProgressView() }
            if !store.refreshStatus.isEmpty { Text(store.refreshStatus).font(Onest.footnote) }
            Button(store.t("x_guide_clear"), role: .destructive) { clearing = true }.disabled(store.guideCount == 0)
            Text(store.t("refreshForeground")).font(Onest.footnote)
        }
        .confirmationDialog(store.t("x_guide_clear_question"), isPresented: $clearing, titleVisibility: .visible) {
            Button(store.t("delete"), role: .destructive) { store.clearGuide() }
        }
        Section(store.t("remind_title")) {
            choice("remind_before", $remindBefore, [0, 5, 10, 15, 30].map { ($0, $0 == 0 ? store.t("remind_start") : store.t("remind_minutes", String($0))) }, id: "settings-remind")
        }
    }

    private func caption(_ title: String, _ hint: String) -> some View {
        VStack(alignment: .leading, spacing: 3) {
            Text(store.t(title))
            Text(hint).font(Onest.caption).foregroundStyle(store.palette.secondary).fixedSize(horizontal: false, vertical: true)
        }
    }

    @ViewBuilder private var launchOptions: some View {
        choice("launch_title", Binding(get: { store.launchMode }, set: { UserDefaults.standard.set($0, forKey: "launchMode"); store.objectWillChange.send() }),
               [("ask", store.t("launch_ask")), ("source", store.t("launch_source")), ("channel", store.t("launch_channel"))], hint: store.t("launch_hint"), id: "launch-mode")
        choice("auto_sleep", $autoSleep, AppStore.autoSleepChoices.map { ($0, $0 == 0 ? store.t("shell_off") : store.t("look_minutes", String($0))) }, hint: store.t("auto_sleep_hint"), id: "auto-sleep")
    }

    private var parentalPage: some View {
        Section(store.t("parental")) {
            if !store.parentalHash.isEmpty {
                SecureField(store.t("currentPin"), text: $currentPin).accessibilityIdentifier("settings-current-pin")
            }
            if store.parentalMatches(currentPin) {
            SecureField(store.t("pin"), text: $newPin).accessibilityIdentifier("settings-pin")
            Button(store.t("save")) { store.setParentalPin(newPin); currentPin = ""; newPin = "" }
                .accessibilityIdentifier("settings-pin-save")
            NavigationLink(store.t("channel")) { ChannelProtection() }
                    .accessibilityIdentifier("settings-channel-lock")
            ForEach(store.index.protectionGroups, id: \.self) { group in
                Toggle(store.groupName(group), isOn: Binding(
                    get: { !store.hiddenGroups.contains(group) },
                    set: { on in
                        if on { store.hiddenGroups.removeAll { $0 == group } }
                        else if !store.hiddenGroups.contains(group) { store.hiddenGroups.append(group) }
                    }
                ))
                if !store.parentalHash.isEmpty {
                Toggle(store.t("lock") + " · " + store.groupName(group), isOn: Binding(
                    get: { store.lockedGroups.contains(group) },
                    set: { on in
                        if on && !store.lockedGroups.contains(group) { store.lockedGroups.append(group) }
                        if !on { store.lockedGroups.removeAll { $0 == group } }
                    }
                ))
            }
        }
        }
        }
    }

    private var exportPage: some View {
        Section(store.t("export")) {
            Text(store.t("credentials")).font(Onest.footnote)
            Button(store.t("export")) { exportSources() }.accessibilityIdentifier("settings-export")
            if let exportURL {
                ShareLink(item: exportURL) { Text(store.t("export")) }
                    .accessibilityIdentifier("settings-share")
            }
            if !importMessage.isEmpty { Text(importMessage) }
            Button(store.t("import")) { importing = true }.accessibilityIdentifier("settings-import")
        }
    }

    private var logPage: some View {
        Section(store.t("log")) {
            Text(store.t("log_hint")).font(Onest.footnote).foregroundStyle(store.palette.secondary)
            TextField(store.t("report_text"), text: $problemText, axis: .vertical).lineLimit(2...5).accessibilityIdentifier("report-text")
            Button(store.t("report_send")) {
                let text = problemText.isEmpty ? "iOS" : problemText, body = AppInfo.report(store)
                sent = "report_sending"
                Task {
                    // Сервер принимает до 20 000 знаков: последние события важнее старых.
                    do {
                        _ = try await AccountAPI.call("POST", "/v1/reports", ["kind": "problem", "text": String((text + "\n\n" + body).prefix(15_000)), "deviceInfo": "YAiPlayer iOS " + AppInfo.version], token: account.session?.token)
                        sent = "report_sent"
                        problemText = ""
                    } catch { sent = "report_failed" }
                }
            }.disabled(sent == "report_sending").accessibilityIdentifier("report-send")
            if !sent.isEmpty { Text(store.t(sent)).font(Onest.caption).foregroundStyle(store.palette.accent) }
            ShareLink(item: AppInfo.report(store)) { Text(store.t("shareLog")) }
            if !store.log.isEmpty {
                Button(store.t("log_clear"), role: .destructive) { store.log = [] }
                Text(store.t("log_masked")).font(Onest.caption).foregroundStyle(store.palette.secondary)
            }
            if store.log.isEmpty { Text(store.t("empty")) }
            ForEach(store.log, id: \.self) { Text($0).font(Onest.footnote) }
        }
    }

    private var aboutPage: some View {
        Section(store.t("about")) {
            Brand(size: 44).frame(maxWidth: .infinity).padding(.vertical, 8)
            Text("YAiPlayer iOS " + AppInfo.version)
            Button(store.t("update_check")) {
                update = "report_sending"
                Task {
                    guard let url = URL(string: "https://raw.githubusercontent.com/eai-apps/YAiPlayer/ios-build/version.json"),
                          let (data, _) = try? await URLSession.shared.data(for: URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData)),
                          let info = try? JSONSerialization.jsonObject(with: data) as? [String: Any], let build = info["build"] as? Int else { update = "timeout"; return }
                    let mine = Int(Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String ?? "") ?? 0
                    update = build > mine ? "update_found" : "update_none"
                }
            }.accessibilityIdentifier("update-check")
            if !update.isEmpty { Text(store.t(update)).font(Onest.caption).foregroundStyle(store.palette.accent) }
            Link(store.t("acc_site"), destination: URL(string: YaiRoutes.site)!)
            Link("Telegram", destination: URL(string: "https://t.me/YAiPlayer")!)
            Text(store.t("about_source")).font(Onest.footnote).foregroundStyle(store.palette.secondary)
            Text("MobileVLCKit 3.7.5 · LGPL 2.1 · Onest · OFL 1.1").font(Onest.footnote).foregroundStyle(store.palette.secondary)
        }
    }

    private var startPage: some View {
        Section(store.t("start")) {
            launchOptions
            NavigationLink(store.t("profile_own")) { ProfileHub() }.accessibilityIdentifier("profile-hub")
            HiddenProfiles()
            Button(store.t("history_clear"), role: .destructive) { store.clearHistory() }.disabled(store.currentProfile == nil)
            Button(store.t("profileChange")) {
                store.leaveProfile()
                dismiss()
            }
            .accessibilityIdentifier("settings-profiles")
        }
    }

    private func exportSources() {
        guard let data = store.exportSources() else { return }
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("yai-sources.json")
        guard (try? data.write(to: url, options: [.atomic, .completeFileProtection])) != nil else { return }
        exportURL = url
    }
}

/// Своя тема у каждого профиля.
private struct EachLook: View {
    @EnvironmentObject var store: AppStore
    var body: some View {
        DisclosureGroup(store.t("set_each")) {
            Text(store.t("set_each_about")).font(Onest.caption).foregroundStyle(store.palette.secondary)
            ForEach(store.profiles.filter { !store.hiddenProfileIDs.contains($0.id) }) { profile in
                Picker(selection: Binding(get: { store.ownLook(profile.id) ?? "" }, set: { store.setLook($0.isEmpty ? nil : $0, for: profile.id) })) {
                    Text(store.t("set_shared")).tag("")
                    Text(store.t("classic")).tag("classic")
                    Text(store.t("look_vizo")).tag("vizo")
                    Text(store.t("look_mate")).tag("mate")
                } label: { HStack { ProfileAvatar(profile: profile, size: 30); Text(store.profileLabel(profile)) } }
                    .accessibilityIdentifier("look-of-" + profile.id)
            }
        }.accessibilityIdentifier("each-look")
    }
}

private struct ChannelProtection: View {
    @EnvironmentObject var store: AppStore
    @State private var query = ""

    @State private var results = [ChannelItem]()

    var body: some View {
        List(query.isEmpty ? store.channels : results) { item in
            VStack(alignment: .leading) {
                Text(item.name).font(Onest.headline)
                Toggle(store.t("hide"), isOn: Binding(get: { item.hidden }, set: {
                    store.setProtection(item, hidden: $0, locked: item.locked)
                }))
                if !store.parentalHash.isEmpty {
                Toggle(store.t("locked"), isOn: Binding(get: { item.locked }, set: {
                    store.setProtection(item, hidden: item.hidden, locked: $0)
                }))
                }
            }
        }
        .searchable(text: $query)
        .scrollContentBackground(.hidden).background(CanvasBackground())
        .task(id: [query, store.index.identity.uuidString]) {
            guard !query.isEmpty else { results = []; return }
            let needle = query, channels = store.channels
            do { try await Task.sleep(nanoseconds: 120_000_000) } catch { return }
            let filtered = await Task.detached { channels.filter { $0.name.matchesQuery(needle) } }.value
            if !Task.isCancelled { results = filtered }
        }
        .navigationTitle(store.t("parental"))
    }
}

private struct HiddenProfiles: View {
    @EnvironmentObject var store: AppStore
    var body: some View {
        DisclosureGroup(store.t("hidden")) {
            ForEach(store.profiles.filter { !$0.guest }) { profile in
                Toggle(profile.name, isOn: Binding(get: { store.hiddenProfileIDs.contains(profile.id) }, set: { hidden in
                    store.hiddenProfileIDs.removeAll { $0 == profile.id }
                    if hidden { store.hiddenProfileIDs.append(profile.id) }
                }))
            }
        }
    }
}
