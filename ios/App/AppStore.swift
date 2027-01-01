// Copyright (C) 2026 YAi. All rights reserved.
import AVFoundation
import Darwin
import Foundation
import YAiCore
import SwiftUI

/// Состояние приложения: профили, вид, открытый плейлист. Загрузка — в Library.swift, просмотр — в Playback.swift.
@MainActor
final class AppStore: ObservableObject {
    // MARK: Профили и вид
    @Published var hiddenProfileIDs: [String] = UserDefaults.standard.stringArray(forKey: "hiddenProfiles") ?? [] {
        didSet { UserDefaults.standard.set(hiddenProfileIDs, forKey: "hiddenProfiles") }
    }
    @Published var profiles: [Profile] = []
    @Published var currentProfile: Profile?
    @Published var language = "ru" { didSet { L10n.locale = Locale(identifier: language) } }
    @Published var theme = "mint" { didSet { Theme.current = theme } }
    @Published var appearance = "dark" { didSet { Theme.dark = appearance != "light" } }
    /// Оболочка открытого профиля. Общая для остальных — [sharedShell].
    @Published var shell = "classic"
    var sharedShell = "classic"
    @Published var mode = "full"

    // MARK: Источники и каталог открытого плейлиста
    @Published var sources: [SourceRecord] = []
    @Published var activeSourceID: String?
    @Published var channels: [ChannelItem] = []
    @Published var movies: [MovieItem] = []
    @Published var index = CatalogIndex()
    @Published var episodes: [String: [EpisodeItem]] = [:]
    @Published var catalogReady = false
    @Published var recent: [String] = []
    /// Недосмотренные фильмы и сериалы.
    @Published var continues: [MovieItem] = []
    var recentMap: [String: [String]] = [:]
    @Published var loading = false
    @Published var refreshStatus = ""
    @Published var refreshProgress: Double?
    @Published var errorText: String?
    @Published var log: [String] = []
    nonisolated let catalog = CatalogStore()
    let account = Account()
    var indexing: Task<Void, Never>?
    var opening: Task<Void, Never>?
    var generation = UUID()
    var verified: (SourceRecord, ParsedPlaylist, Date)?
    @Published var checkedGroups: [String] = []

    // MARK: Телепрограмма
    @Published var guideRevision = UUID()
    var guideIndex: [String: [ProgrammeItem]] = [:]
    var guideAnchor: Date?
    var guidePending = [String]()
    @Published var guideLoading = false
    @Published var guideCount = 0
    @Published var guideSize: Int64 = 0
    @Published var guideOffers = [String]()
    var pastAsked: [String: Date] = [:]

    // MARK: Настройки
    @Published var wifiOnly = false
    /// Сколько прошедших дней хранить; 0 — сколько даёт провайдер.
    @Published var keepDays = 0
    /// Плитки после выбора «Гость».
    @Published var guestStart = false
    @Published var futureDays = UserDefaults.standard.object(forKey: "guideFuture") as? Int ?? 7 {
        didSet { UserDefaults.standard.set(futureDays, forKey: "guideFuture") }
    }
    /// В котором часу обновлять программу; -1 — когда удобно.
    @Published var guideHour = UserDefaults.standard.object(forKey: "guideHour") as? Int ?? -1 {
        didSet { UserDefaults.standard.set(guideHour, forKey: "guideHour") }
    }
    @Published var refreshHours = 72
    @Published var refreshMode = UserDefaults.standard.string(forKey: "guideRefreshMode") ?? "interval" {
        didSet { UserDefaults.standard.set(refreshMode, forKey: "guideRefreshMode") }
    }
    @Published var refreshMinute = UserDefaults.standard.integer(forKey: "guideRefreshMinute") {
        didSet { UserDefaults.standard.set(refreshMinute, forKey: "guideRefreshMinute") }
    }
    @Published var weekSlots: [Int] = UserDefaults.standard.array(forKey: "guideSlots") as? [Int] ?? [1980, 2340, 2580, 3420] {
        didSet { UserDefaults.standard.set(weekSlots, forKey: "guideSlots") }
    }
    @Published var parentalHash = ""
    @Published var hiddenGroups: [String] = [] { didSet { rebuildIndex() } }
    @Published var lockedGroups: [String] = []
    /// Категории, которым PIN уже ввели; забывается при выходе из профиля.
    @Published var unlockedGroups = Set<String>()
    var hasPin: Bool { !parentalHash.isEmpty }

    // MARK: Экран и просмотр
    @Published var showSettings = false
    @Published var requestedTab: String?
    var pendingLocalPlayback: MovieItem?
    @Published var playing: ChannelItem?
    @Published var playingMovie: MovieItem?
    @Published var catchupURL: String?
    @Published var catchupTitle: String?
    @Published var catchupProgramme: ProgrammeItem?
    @Published var pendingLocked: ChannelItem?
    var pendingProgramme: ProgrammeItem?
    var pendingQueue: [ChannelItem]?
    /// Каналы, которые листает плеер: избранное целиком, категория или поиск. Пусто — все.
    var zapQueue: [String] = []
    /// Меняется, когда плеер закрыли: список встаёт на последний канал.
    @Published var returned = UUID()
    @Published var queue: [MovieItem] = []
    @Published var activeSeries: MovieItem?
    var advancing = false
    @Published var sleepDeadline: Date?
    var sleepAuto = false
    var sleepDeclined = false
    let previewPlayer = AVPlayer()
    var previewURL: String?
    let episodeQueue = DispatchQueue(label: "com.yai.iptv.episodes")

    init() {
        loadSettings()
        if profiles.isEmpty {
            profiles = [
                Profile(id: Profile.guests[0], name: "", pin: nil, guest: true),
            ]
            save()
        }
        splitGuests()
        shell = sharedShell
        startRefreshLoop()
        loadEpisodes()
        catalogReady = true
        account.store = self
        quickStart()
        Task { [weak self] in
            // Вход в аккаунт не задерживает первый экран: обмен начинается после него.
            try? await Task.sleep(nanoseconds: 2_000_000_000)
            while let self {
                if self.playing == nil && self.playingMovie == nil { await self.account.sync() }
                try? await Task.sleep(nanoseconds: 300_000_000_000)
            }
        }
    }

    func t(_ key: String) -> String { L10n.t(key, language) }
    func t(_ key: String, _ value: String) -> String { t(key).replacingOccurrences(of: "%@", with: value) }

    // MARK: Профили

    func profileLabel(_ profile: Profile) -> String {
        if profile.guest {
            let number = (Profile.guests.firstIndex(of: profile.id) ?? 0) + 1
            return number == 1 ? t("guest") : t("guest_number", String(number))
        }
        if profile.id == Profile.home && (profile.name.isEmpty || L10n.languages.contains { L10n.t("library_default_profile", $0) == profile.name }) {
            return t("library_default_profile")
        }
        return profile.name
    }

    /// Свои названия категорий профиля в этом источнике. Хранятся на устройстве: в записи аккаунта для них нет поля.
    private var namesKey: String { "names." + (currentProfile?.id ?? "") + "|" + (activeSourceID ?? "") }
    private var ownNames: [String: String] { UserDefaults.standard.dictionary(forKey: namesKey) as? [String: String] ?? [:] }

    func renameGroup(_ raw: String, _ name: String) {
        var names = ownNames
        let text = name.trimmingCharacters(in: .whitespacesAndNewlines)
        names[raw] = text.isEmpty || text == raw ? nil : text
        objectWillChange.send()
        UserDefaults.standard.set(names, forKey: namesKey)
    }

    func groupName(_ raw: String) -> String {
        if raw.hasPrefix("yai-default-") { return t(String(raw.dropFirst("yai-default-".count))) }
        if !ownNames.isEmpty, let own = ownNames[raw] { return own }
        return raw
    }

    /// ASK — «Кто смотрит?», source — сразу последний профиль, channel — сразу последний канал.
    var launchMode: String {
        get { UserDefaults.standard.string(forKey: "launchMode") ?? "ask" }
        set { objectWillChange.send(); UserDefaults.standard.set(newValue, forKey: "launchMode") }
    }

    private func quickStart() {
        guard launchMode != "ask", let id = UserDefaults.standard.string(forKey: "lastProfile"),
              let profile = profiles.first(where: { $0.id == id }), (profile.pin ?? "").isEmpty, !hiddenProfileIDs.contains(id) else { return }
        select(profile)
        guard launchMode == "channel" else { return }
        Task {
            await opening?.value
            if let last = recent.first, let channel = index.byID[last], !needsPin(channel) { openChannel(channel) }
        }
    }

    func select(_ profile: Profile) {
        guestStart = false
        closePlayer()
        unlockedGroups = []
        activeSeries = nil
        queue.removeAll()
        currentProfile = profile
        recent = recentMap[profile.id] ?? []
        shell = look(profile.id)
        UserDefaults.standard.set(profile.id, forKey: "lastProfile")
        let saved = UserDefaults.standard.string(forKey: "active." + profile.id)
        let mine = sourcesForCurrent().filter(\.enabled)
        activate(mine.first { $0.id == saved } ?? mine.first)
    }

    /// Назад к «Кто смотрит?».
    func leaveProfile() {
        pausePreview()
        closePlayer()
        currentProfile = nil
        activate(nil)
        recent = []
        shell = sharedShell
    }

    func addProfile(name: String, pin: String?, color: Int = 0) {
        // В аккаунте профиль создаёт сервер, и он появляется на всех устройствах.
        if account.session != nil {
            Task { do { try await account.createProfile(name) } catch { errorText = t("acc_error_" + ((error as? AccountError)?.code ?? "server_error")) } }
            return
        }
        let stored = (pin?.isEmpty == false) ? PinHash.make(pin!) : nil
        profiles.append(Profile(id: UUID().uuidString, name: name, pin: stored, guest: false, color: color))
        save()
    }

    func pinMatches(_ profile: Profile, _ pin: String) -> Bool { PinHash.matches(pin, stored: profile.pin) }

    func editProfile(_ profile: Profile, current: String, name: String, replacement: String, remove: Bool, color: Int) -> Bool {
        guard !profile.guest, let index = profiles.firstIndex(where: { $0.id == profile.id }),
              (profiles[index].pin ?? "").isEmpty || pinMatches(profiles[index], current) else { return false }
        let label = name.trimmingCharacters(in: .whitespacesAndNewlines)
        if !label.isEmpty && label != profiles[index].name {
            profiles[index].name = label
            if let server = profile.serverID { Task { try? await account.renameProfile(server, label) } }
        }
        profiles[index].color = color
        if remove { profiles[index].pin = nil }
        else if !replacement.isEmpty { profiles[index].pin = PinHash.make(replacement) }
        if currentProfile?.id == profile.id { currentProfile = profiles[index] }
        save()
        return true
    }

    /// Вместе с профилем уходят его плейлисты, избранное и история.
    func deleteProfile(_ profile: Profile, pin: String) -> Bool {
        guard !profile.guest, profile.id != Profile.home, pinMatches(profile, pin) else { return false }
        if currentProfile?.id == profile.id { leaveProfile() }
        if let server = profile.serverID {
            Task { do { try await account.deleteProfile(server) } catch { errorText = t("acc_error_server_error") } }
            return true
        }
        for source in sources where source.profileId == profile.id { deleteSource(source) }
        removeLocalProfile(profile)
        return true
    }

    /// Подпрофиль без своего плейлиста убирается; в аккаунте — после того как ушло само удаление плейлиста.
    func dropEmptied(_ profile: Profile) {
        if currentProfile?.id == profile.id { leaveProfile() }
        if let server = profile.serverID {
            Task {
                await account.sync()
                do { try await account.deleteProfile(server) } catch { errorText = t("acc_error_server_error") }
            }
        } else { removeLocalProfile(profile) }
    }

    private func removeLocalProfile(_ profile: Profile) {
        profiles.removeAll { $0.id == profile.id }
        hiddenProfileIDs.removeAll { $0 == profile.id }
        recentMap[profile.id] = nil
        catalog.forget(profile: profile.id)
        for key in UserDefaults.standard.dictionaryRepresentation().keys
        where key.hasPrefix("position." + profile.id + ".") || key.hasPrefix("episode." + profile.id + ".") || key == "active." + profile.id || key == "look." + profile.id {
            UserDefaults.standard.removeObject(forKey: key)
        }
        save()
    }

    // MARK: Гости

    private func owned(by guest: String) -> [SourceRecord] { sources.filter { $0.profileId == guest && !$0.isDemo } }

    /// Без регистрации гостю два источника (плейлисты или портал); уже добавленные сверх этого остаются.
    static let guestLimit = 2
    var unregisteredGuest: Bool { currentProfile?.guest == true && account.session == nil }
    var guestSourceCount: Int { sources.filter { ($0.shared || Profile.guests.contains($0.profileId)) && !$0.isDemo }.count }
    var guestFull: Bool { unregisteredGuest && guestSourceCount >= Self.guestLimit }

    /// Кому отдать новый источник: сам гость, если у него пусто, иначе следующий свободный. nil — все четыре заняты.
    func guestSlot(_ current: String) -> String? { ([current] + Profile.guests).first { owned(by: $0).isEmpty } }

    /// Раньше гость держал плейлист и портал вместе, и списки смешивались. Разводим один раз:
    /// открытый остаётся, остальные получают следующие гости вместе с избранным и историей.
    private func splitGuests() {
        for guest in Profile.guests {
            let own = owned(by: guest)
            guard own.count > 1 else { continue }
            let open = UserDefaults.standard.string(forKey: "active." + guest)
            let stays = own.first { $0.id == open } ?? own[0]
            for source in own where source.id != stays.id {
                guard let free = guestSlot(guest), let i = sources.firstIndex(where: { $0.id == source.id }) else { return }
                ensureGuest(free)
                sources[i].profileId = free
                handOver(source, from: guest, to: free)
            }
        }
        save()
    }

    private func handOver(_ source: SourceRecord, from: String, to: String) {
        catalog.handOver(prefix: source.prefix, from: from, to: to)
        let moved = (recentMap[from] ?? []).filter { $0.hasPrefix(source.prefix) }
        recentMap[from]?.removeAll { $0.hasPrefix(source.prefix) }
        recentMap[to] = moved + (recentMap[to] ?? [])
        let defaults = UserDefaults.standard
        for (key, value) in defaults.dictionaryRepresentation() {
            for kind in ["position.", "episode."] where key.hasPrefix(kind + from + "." + source.prefix) {
                defaults.set(value, forKey: kind + to + "." + key.dropFirst((kind + from + ".").count))
                defaults.removeObject(forKey: key)
            }
        }
    }

    func ensureGuest(_ id: String) {
        guard !profiles.contains(where: { $0.id == id }) else { return }
        let guest = Profile(id: id, name: "", pin: nil, guest: true)
        let place = (profiles.lastIndex { $0.guest } ?? -1) + 1
        profiles.insert(guest, at: place)
    }


    // MARK: Оформление

    var palette: Palette {
        let dark = appearance == "system" ? UITraitCollection.current.userInterfaceStyle != .light : appearance != "light"
        return Theme.palette(name: theme, dark: dark)
    }

    func ownLook(_ profile: String) -> String? {
        UserDefaults.standard.string(forKey: "look." + profile).flatMap { ["classic", "vizo", "mate"].contains($0) ? $0 : nil }
    }

    /// Тема профиля: своя, у гостя без своей — VIZO, у остальных общая.
    func look(_ profile: String) -> String { ownLook(profile) ?? (Profile.guests.contains(profile) ? "vizo" : sharedShell) }

    func setLook(_ name: String?, for profile: String) {
        objectWillChange.send()
        if let name { UserDefaults.standard.set(name, forKey: "look." + profile) }
        else { UserDefaults.standard.removeObject(forKey: "look." + profile) }
        if currentProfile?.id == profile { shell = look(profile) }
    }

    /// Тему выбрали внутри профиля: у гостя и у профиля со своей темой меняется только она.
    func pickLook(_ name: String) {
        if let profile = currentProfile, profile.guest || ownLook(profile.id) != nil { setLook(name, for: profile.id); shell = name }
        else { sharedShell = name; shell = name }
        save()
    }

    // MARK: Родительский контроль

    func setParentalPin(_ pin: String) {
        parentalHash = pin.isEmpty ? "" : PinHash.make(pin)
        if pin.isEmpty { lockedGroups = []; hiddenProfileIDs = [] }
        save()
    }

    func parentalMatches(_ pin: String) -> Bool { !hasPin || PinHash.matches(pin, stored: parentalHash) }

    /// Без заданного PIN спрашивать нечего: закрытые каналы открываются как обычные.
    func needsPin(_ channel: ChannelItem) -> Bool { hasPin && (channel.locked || (lockedGroups.contains(channel.group) && !unlockedGroups.contains(channel.group))) }

    // MARK: Хранение

    func persistSettings() { save() }

    func save() {
        let snap = AppSnapshot(profiles: profiles, sources: sources, recent: recentMap, language: language, theme: theme,
            appearance: appearance, shell: sharedShell, mode: mode, wifiOnly: wifiOnly, keepDays: keepDays, hiddenGroups: hiddenGroups,
            refreshHours: refreshHours, parentalHash: parentalHash, lockedGroups: lockedGroups)
        if let data = try? JSONEncoder().encode(snap) {
            try? data.write(to: fileURL(), options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
        }
    }

    private func loadSettings() {
        guard let data = try? Data(contentsOf: fileURL()), let snap = try? JSONDecoder().decode(AppSnapshot.self, from: data) else { return }
        profiles = snap.profiles
        sources = snap.sources
        recentMap = snap.recent
        language = snap.language
        theme = Theme.names.contains(snap.theme) ? snap.theme : "mint"
        appearance = snap.appearance
        sharedShell = snap.shell
        mode = snap.mode
        wifiOnly = snap.wifiOnly
        keepDays = [0, 7, 14].contains(snap.keepDays) ? snap.keepDays : [1, 3].contains(snap.keepDays) ? 7 : 0
        parentalHash = snap.parentalHash ?? ""
        refreshHours = snap.refreshHours ?? 72
        hiddenGroups = snap.hiddenGroups
        lockedGroups = snap.lockedGroups ?? []
    }

    func fileURL() -> URL {
        let dir = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir.appendingPathComponent("yai-state.json")
    }

    func note(_ message: String) {
        log.insert(Date().shown(date: .numeric, time: .standard) + "  " + LogRedactor.clean(message), at: 0)
        if log.count > 100 { log.removeLast() }
    }

    // MARK: Замер

    nonisolated func runBenchmark() async {
        let dir = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        let marker = dir.appendingPathComponent("yai-benchmark.txt")
        try? "benchmark=started\n".write(to: marker, atomically: true, encoding: .utf8)
        let started = Date()
        func ms(_ from: Date) -> Int { Int(Date().timeIntervalSince(from) * 1000) }
        let list = FileManager.default.temporaryDirectory.appendingPathComponent("bench.m3u")
        FileManager.default.createFile(atPath: list.path, contents: Data("#EXTM3U\n".utf8))
        if let file = try? FileHandle(forWritingTo: list) {
            _ = try? file.seekToEnd()
            for start in stride(from: 0, to: 150_000, by: 5_000) {
                var part = ""
                for i in start..<start + 5_000 {
                    part += i < 50_000 ? "#EXTINF:-1 group-title=\"Группа \(i % 40)\",Канал \(i)\nhttps://example.invalid/live/\(i).m3u8\n"
                        : "#EXTINF:-1 group-title=\"Фильмы\",Фильм \(i)\nhttps://example.invalid/movie/\(i).mp4\n"
                }
                try? file.write(contentsOf: Data(part.utf8))
            }
            try? file.close()
        }
        let parsedAt = Date()
        let parsed = (try? PlaylistParser.convert(CoreBridge.shared.playlist(path: list.path), prefix: "bench|")) ?? ParsedPlaylist()
        let parseMs = ms(parsedAt), writeAt = Date()
        catalog.save(source: "bench", channels: parsed.channels, films: parsed.movies, shows: [])
        let writeMs = ms(writeAt), readAt = Date()
        let channelsBack = catalog.channels(source: "bench", profile: "bench")
        let moviesBack = catalog.movies(source: "bench", profile: "bench")
        let readMs = ms(readAt), indexAt = Date()
        let index = CatalogIndex.build(channels: channelsBack, movies: moviesBack, hidden: [], order: parsed.groups, edit: PlaylistEdit())
        let indexMs = ms(indexAt), guideAt = Date()
        // 5 000 каналов на трое суток: столько передач даёт большой портал.
        let base = floor(Date().timeIntervalSince1970 / 3600) * 3600 - 36 * 3600
        for start in stride(from: 0, to: 5_000, by: 100) {
            catalog.add(source: "bench", programmes: channelsBack[start..<start + 100].flatMap { channel in
                (0..<72).map { hour in
                    ProgrammeItem(id: "", channelId: channel.id, title: "Передача \(hour)", start: base + Double(hour) * 3600, stop: base + Double(hour + 1) * 3600, detail: "Описание")
                }
            })
        }
        let guideWriteMs = ms(guideAt), windowAt = Date()
        let now = Date().timeIntervalSince1970
        let window = catalog.guide(source: "bench", windows: [now - 6 * 3600...now + 24 * 3600])
        let guideReadMs = ms(windowAt)
        let report = """
        channels=\(channelsBack.count)
        movies=\(moviesBack.count)
        parseMs=\(parseMs)
        writeMs=\(writeMs)
        readMs=\(readMs)
        indexMs=\(indexMs)
        groups=\(index.names.count)
        guideRows=\(catalog.guideCount(source: "bench"))
        guideWriteMs=\(guideWriteMs)
        guideWindowMs=\(guideReadMs)
        guideWindowChannels=\(window.count)
        totalMs=\(ms(started))
        memoryMB=\(memoryMB())
        """
        catalog.delete(source: "bench")
        try? FileManager.default.removeItem(at: list)
        try? report.write(to: marker, atomically: true, encoding: .utf8)
    }

    nonisolated private func memoryMB() -> Int {
        var info = mach_task_basic_info()
        var count = mach_msg_type_number_t(MemoryLayout<mach_task_basic_info>.size) / 4
        let result = withUnsafeMutablePointer(to: &info) {
            $0.withMemoryRebound(to: integer_t.self, capacity: Int(count)) {
                task_info(mach_task_self_, task_flavor_t(MACH_TASK_BASIC_INFO), $0, &count)
            }
        }
        guard result == KERN_SUCCESS else { return -1 }
        return Int(info.resident_size / 1_048_576)
    }
}
