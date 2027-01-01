// Copyright (C) 2026 YAi. All rights reserved.
import Foundation
import Network
import YAiCore

/// Плейлисты, их каталог и телепрограмма. Открыт всегда один плейлист, остальные лежат в базе.
extension AppStore {
    // MARK: Какой плейлист открыт

    func sourcesForCurrent() -> [SourceRecord] {
        guard let profile = currentProfile else { return [] }
        let picks = Set(profile.picks ?? [])
        return sources.filter { $0.profileId == profile.id || $0.shared || picks.contains($0.id) }
    }

    var activeSource: SourceRecord? { activeSourceID.flatMap { id in sources.first { $0.id == id } } }

    func source(of id: String) -> SourceRecord? {
        guard let end = id.firstIndex(of: "|") else { return nil }
        let key = String(id[..<end])
        return sources.first { $0.id == key }
    }

    func activate(_ source: SourceRecord?) {
        let token = UUID()
        generation = token
        opening?.cancel()
        indexing?.cancel()
        pausePreview()
        previewURL = nil
        channels = []
        movies = []
        continues = []
        index = CatalogIndex()
        guideIndex = [:]
        guideAnchor = nil
        guideRevision = UUID()
        guideCount = 0
        guideOffers.removeAll()
        refreshStatus = ""
        activeSourceID = source?.id
        guard let source, let profile = currentProfile?.id else { catalogReady = true; return }
        UserDefaults.standard.set(source.id, forKey: "active." + profile)
        UserDefaults.standard.set(true, forKey: "opened." + source.id)
        if source.updatedAt == nil { UserDefaults.standard.removeObject(forKey: "tried." + source.id) }
        catalogReady = false
        opening = Task {
            await loadActive(token)
            guard token == generation, !Task.isCancelled else { return }
            // Обновление идёт отдельно: каналы уже на экране и открываются.
            Task { if token == generation { await refreshIfDue(launch: true) } }
        }
    }

    private func loadActive(_ token: UUID) async {
        guard let source = activeSource, let profile = currentProfile?.id else { catalogReady = true; return }
        let hidden = Set(hiddenGroups), order = source.groupOrder ?? [], edit = savedEdit(profile, source.id)
        let loaded = await Task.detached(priority: .userInitiated) { [catalog] in
            let channels = catalog.channels(source: source.id, profile: profile)
            let movies = catalog.movies(source: source.id, profile: profile)
            return (channels, movies, CatalogIndex.build(channels: channels, movies: movies, hidden: hidden, order: order, edit: edit))
        }.value
        guard token == generation else { return }
        channels = loaded.0
        movies = loaded.1
        index = loaded.2
        catalogReady = true
        await reloadHistory()
        await reloadGuide()
        account.changed()
    }

    func rebuildIndex() {
        indexing?.cancel()
        let token = generation, channels = channels, movies = movies
        let hidden = Set(hiddenGroups), order = activeSource?.groupOrder ?? []
        let edit = currentProfile.flatMap { p in activeSourceID.map { savedEdit(p.id, $0) } } ?? PlaylistEdit()
        indexing = Task {
            let next = await Task.detached(priority: .userInitiated) {
                CatalogIndex.build(channels: channels, movies: movies, hidden: hidden, order: order, edit: edit)
            }.value
            guard !Task.isCancelled, token == generation else { return }
            index = next
        }
    }

    func visibleMovies() -> [MovieItem] { index.videos }
    func visibleChannels() -> [ChannelItem] { index.channels }

    // MARK: Проверка и сохранение

    func clearVerification() { verified = nil; checkedGroups = [] }

    private func sourceIssue(_ source: SourceRecord) -> String? {
        let others = sourcesForCurrent().filter { $0.id != source.id && !$0.isDemo }
        if others.contains(where: { $0.kind == source.kind && $0.url == source.url && $0.login == source.login && $0.mac == source.mac }) { return t("duplicateSource") }
        let added = !source.isDemo && !sources.contains { $0.id == source.id }
        if added && guestFull { return t("src_guest_two") }
        // У каждого гостя свой источник: лишний получает следующий гость.
        if added && currentProfile?.guest == true && !source.shared && guestSlot(source.profileId) == nil {
            return t("src_guest_limit")
        }
        return nil
    }

    /// Проверить источник, сохранить и обновить. nil — всё получилось, иначе текст ошибки.
    func checkAndSave(_ source: SourceRecord, checkOnly: Bool = false, open: Bool = false, rest: Bool = false) async -> String? {
        guard !loading, currentProfile != nil else { return t("retry") }
        let old = sources.first { $0.id == source.id }
        if let issue = sourceIssue(source) { return issue }
        loading = true
        defer { loading = false }
        do {
            var saved = source
            saved.url = saved.url.trimmingCharacters(in: .whitespacesAndNewlines)
            if saved.name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { saved.name = URL(string: saved.url)?.host ?? t(saved.kind) }
            if saved.kind == "stalker" {
                let mac = CoreBridge.shared.normalizeMac(mac: saved.mac.isEmpty ? steadyMac(saved) : saved.mac)
                guard !mac.isEmpty else { return t("src_error_mac") }
                saved.mac = mac
            }
            // Видеоклуб портала — это тысячи страниц. Сначала каналы, остальное следом, уже с каналами на экране.
            let ready = !checkOnly && verified.map { $0.0.connection == saved.connection && $0.2 > Date() } == true
            let liveFirst = !checkOnly && !ready && saved.kind == "stalker" && old?.updatedAt == nil && saved.loadLive != "off"
                && [saved.loadMovies, saved.loadSeries].contains { $0 != "off" && !(old == nil && $0 == "later") }
            if saved.kind == "stalker" { CoreBridge.shared.clearPortalTrace() }
            var loaded: ParsedPlaylist
            if !checkOnly, let cached = verified, cached.0.connection == saved.connection, cached.2 > Date() { loaded = cached.1 }
            else {
                var asked = saved
                if liveFirst { asked.loadMovies = "off"; asked.loadSeries = "off" }
                loaded = try await loadSource(asked, first: old == nil || rest)
                if liveFirst { loaded.moviesFailed = true; loaded.seriesFailed = true }
            }
            verified = nil
            let partial = liveFirst || [saved.loadLive, saved.loadMovies, saved.loadSeries].contains { $0 == "off" || $0 == "later" }
            if loaded.channels.isEmpty && loaded.movies.isEmpty && !partial { return t("noContent") }
            if checkOnly {
                checkedGroups = loaded.groups + Array(Set(loaded.channels.map(\.group)).union(loaded.movies.map(\.group)).subtracting(loaded.groups)).sorted()
                verified = (saved, loaded, Date().addingTimeInterval(120))
                return nil
            }
            // Пока плейлист качался, его могли удалить или сменить профиль.
            guard let profile = currentProfile, old == nil || sources.contains(where: { $0.id == saved.id }) else { return t("cancel") }
            let excluded = Set(saved.excludedGroups ?? []), skipAdult = saved.skipAdult == true
            let filtered = await Task.detached { Self.filter(loaded, excluded: excluded, skipAdult: skipAdult) }.value
            guard !filtered.channels.isEmpty || !filtered.movies.isEmpty || partial else { return t("noContent") }

            // У гостя уже есть свой источник: новый получает следующий гость.
            var target = profile
            if old == nil, profile.guest, !saved.shared, !saved.isDemo, let slot = guestSlot(profile.id), slot != profile.id {
                ensureGuest(slot)
                saved.profileId = slot
                target = profiles.first { $0.id == slot } ?? profile
            }
            saved.groupOrder = filtered.groups
            saved.foundGuides = filtered.guides
            saved.expiresAt = filtered.expiresAt ?? saved.expiresAt
            saved.updatedAt = Date().timeIntervalSince1970
            if old.map(Account.print) != Account.print(saved) { saved.editedAt = saved.updatedAt }
            let source = saved.id
            await Task.detached { [catalog] in
                catalog.save(source: source, channels: filtered.channels,
                             films: filtered.moviesFailed ? nil : filtered.movies.filter { !$0.series },
                             shows: filtered.seriesFailed ? nil : filtered.movies.filter(\.series))
            }.value
            if let i = sources.firstIndex(where: { $0.id == source }) {
                // Пока шла загрузка, плейлист могли выключить или сделать общим.
                if let old, sources[i].enabled != old.enabled { saved.enabled = sources[i].enabled }
                if let old, sources[i].profileId != old.profileId { saved.profileId = sources[i].profileId }
                saved.guideUpdatedAt = sources[i].guideUpdatedAt
                // Номер записи мог прийти от аккаунта, пока плейлист качался.
                saved.rev = sources[i].rev
                saved.synced = sources[i].synced
                sources[i] = saved
            } else { sources.append(saved) }
            episodes = episodes.filter { !$0.key.hasPrefix(saved.prefix) }.merging(filtered.episodes) { _, new in new }
            cacheEpisodes()
            save()
            account.sourceRestored(saved.id)
            account.changed()

            if target.id != profile.id { select(target); UserDefaults.standard.set(source, forKey: "active." + target.id) }
            if !saved.enabled {
                if activeSourceID == source { activate(sourcesForCurrent().first(where: \.enabled)) }
                return nil
            }
            if activeSourceID == source { await loadActive(generation) }
            else if open || activeSource == nil || target.id != profile.id { activate(saved); await opening?.value }
            // Каналы уже видны; программа догружается отдельно.
            if liveFirst {
                note(saved.kind + ": каналы загружены (" + String(filtered.channels.count) + ")\n" + CoreBridge.shared.portalTrace())
                let first = old == nil
                Task {
                    while loading { try? await Task.sleep(nanoseconds: 300_000_000) }
                    guard let next = sources.first(where: { $0.id == source }), next.enabled else { return }
                    _ = await checkAndSave(next, rest: first)
                }
                return nil
            }
            Task { await refreshGuide(source) }
            return filtered.moviesFailed || filtered.seriesFailed ? softNote(t("moviesKept")) : nil
        } catch {
            let message = human(error)
            var line = source.kind + ": " + message
            if let failure = error as? SourceFailure, case .code(let code) = failure { line += " [" + code + "]" }
            if source.kind == "stalker" {
                line += "\nлогин " + (source.login.isEmpty ? "не задан" : "задан") + ", MAC " + (source.mac.isEmpty ? "придуман приложением" : "задан")
                line += "\n" + CoreBridge.shared.portalTrace()
            } else { line += " (" + String((error as NSError).code) + ")" }
            note(line)
            return message
        }
    }

    private func softNote(_ text: String) -> String? { refreshStatus = text; note(text); return nil }

    /// Постоянный MAC: зависит от портала и логина, поэтому портал видит одно и то же устройство.
    func steadyMac(_ source: SourceRecord) -> String {
        var portal = source.url.trimmingCharacters(in: .whitespacesAndNewlines)
        while portal.hasSuffix("/") { portal.removeLast() }
        let login = source.login.trimmingCharacters(in: .whitespacesAndNewlines)
        return CoreBridge.shared.generateMac(seed: [portal, login, login.isEmpty ? source.id : ""].joined(separator: "|"))
    }

    nonisolated private static func filter(_ input: ParsedPlaylist, excluded: Set<String>, skipAdult: Bool) -> ParsedPlaylist {
        guard !excluded.isEmpty || skipAdult else { return input }
        var output = input
        let words = ["18+", "xxx", "adult", "эрот", "ерот"]
        func accept(_ name: String, _ group: String) -> Bool {
            !excluded.contains(group) && (!skipAdult || !words.contains { (group + " " + name).matchesQuery($0) })
        }
        output.channels = input.channels.filter { (!skipAdult || !$0.locked) && accept($0.name, $0.group) }
        output.movies = input.movies.filter { accept($0.name, $0.group) }
        let shows = Set(output.movies.map(\.id))
        output.episodes = input.episodes.filter { shows.contains($0.key) }
        return output
    }

    private func providerConfig(_ source: SourceRecord) throws -> String {
        var local = source
        if local.timezone?.isEmpty != false { local.timezone = TimeZone.current.identifier }
        if local.portalLanguage?.isEmpty != false { local.portalLanguage = language }
        local.groupOrder = nil
        local.foundGuides = nil
        return String(decoding: try JSONEncoder().encode(local), as: UTF8.self)
    }

    private func loadSource(_ source: SourceRecord, first: Bool) async throws -> ParsedPlaylist {
        let prefix = source.prefix
        // «Позже» пропускаем только при добавлении, «выключено» — всегда.
        let modes: [(String, String?)] = [("live", source.loadLive), ("movies", source.loadMovies), ("series", source.loadSeries)]
        var skip = [String]()
        for (part, mode) in modes where mode == "off" || (first && mode == "later") { skip.append(part) }
        let skipped = skip
        if source.kind != "m3u" {
            let answer = try await CoreBridge.shared.catalog(config: providerConfig(source), skip: skipped.joined(separator: ","))
            return try await Task.detached { try PlaylistParser.convert(answer, prefix: prefix) }.value
        }
        let file: URL, temporary: Bool
        if source.isDemo { (file, temporary) = (try Self.demoFile(), true) }
        else if source.url.hasPrefix("yai-list:") {
            let text = try await account.uploadedPlaylist(String(source.url.dropFirst("yai-list:".count)))
            file = FileManager.default.temporaryDirectory.appendingPathComponent("load-" + UUID().uuidString)
            try text.write(to: file)
            temporary = true
        } else if source.url.hasPrefix("/") { (file, temporary) = (Self.imported(source.url), false) }
        else { (file, temporary) = (try await Self.download(source.url, agent: source.agent), true) }
        return try await Task.detached {
            defer { if temporary { try? FileManager.default.removeItem(at: file) } }
            var result = try PlaylistParser.convert(CoreBridge.shared.playlist(path: file.path), prefix: prefix, m3u: true)
            if skipped.contains("live") { result.channels = [] }
            if skipped.contains("movies") { result.movies.removeAll { !$0.series } }
            if skipped.contains("series") { result.movies.removeAll(where: \.series); result.episodes = [:] }
            return result
        }.value
    }

    /// После обновления приложения путь к его папке меняется: файл ищем по имени.
    nonisolated private static func imported(_ path: String) -> URL {
        let saved = URL(fileURLWithPath: path)
        if FileManager.default.fileExists(atPath: path) { return saved }
        return FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("imports", isDirectory: true).appendingPathComponent(saved.lastPathComponent)
    }

    nonisolated private static func download(_ address: String, agent: String?) async throws -> URL {
        guard let url = URL(string: address) ?? address.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed).flatMap({ URL(string: $0) }),
              ["http", "https"].contains(url.scheme?.lowercased() ?? "") else { throw URLError(.badURL) }
        var request = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 60)
        if let agent, !agent.isEmpty { request.setValue(agent, forHTTPHeaderField: "User-Agent") }
        let (temporary, response) = try await URLSession.shared.download(for: request)
        if let http = response as? HTTPURLResponse, !(200..<300).contains(http.statusCode) {
            try? FileManager.default.removeItem(at: temporary)
            throw URLError([401, 403].contains(http.statusCode) ? .userAuthenticationRequired : .badServerResponse)
        }
        let kept = FileManager.default.temporaryDirectory.appendingPathComponent("load-" + UUID().uuidString)
        try FileManager.default.moveItem(at: temporary, to: kept)
        return kept
    }

    // MARK: Изменения

    /// [tell] — сказать аккаунту: удалённое здесь исчезнет и на других устройствах.
    func deleteSource(_ source: SourceRecord, tell: Bool = true) {
        if tell { account.sourceRemoved(source) }
        sources.removeAll { $0.id == source.id }
        guideOffers.removeAll { $0 == source.id }
        episodes = episodes.filter { !$0.key.hasPrefix(source.prefix) }
        cacheEpisodes()
        catalog.delete(source: source.id)
        for key in recentMap.keys { recentMap[key]?.removeAll { $0.hasPrefix(source.prefix) } }
        recent.removeAll { $0.hasPrefix(source.prefix) }
        for key in ["opened.", "guideShift."] { UserDefaults.standard.removeObject(forKey: key + source.id) }
        if source.url.hasPrefix("/") { try? FileManager.default.removeItem(at: Self.imported(source.url)) }
        save()
        if activeSourceID == source.id { activate(sourcesForCurrent().first(where: \.enabled)) }
    }

    /// Подпрофили, которые существуют ради этого источника: вместе с ним уходят. Главный и первый гость остаются.
    func profilesLost(with source: SourceRecord) -> [Profile] {
        profiles.filter { profile in
            guard profile.main != true, profile.id != Profile.home, profile.id != Profile.guests[0] else { return false }
            let mine = sources.filter { !$0.isDemo && ($0.profileId == profile.id || (profile.picks ?? []).contains($0.id)) }
            return mine.count == 1 && mine[0].id == source.id
        }
    }

    /// Удаление по просьбе человека: плейлист и его подпрофиль — одно и то же.
    func removeSource(_ source: SourceRecord) {
        let lost = profilesLost(with: source)
        deleteSource(source)
        for profile in lost { dropEmptied(profile) }
    }

    func setEnabled(_ source: SourceRecord, _ enabled: Bool) {
        guard let i = sources.firstIndex(where: { $0.id == source.id }) else { return }
        sources[i].enabled = enabled
        save()
        if !enabled && activeSourceID == source.id { activate(sourcesForCurrent().first(where: \.enabled)) }
        else if enabled && activeSource == nil { activate(sources[i]) }
    }

    /// Общий плейлист видят все профили, свой — только этот.
    func setShared(_ source: SourceRecord, _ shared: Bool) {
        guard let profile = currentProfile, let i = sources.firstIndex(where: { $0.id == source.id }) else { return }
        if !shared && profile.guest && guestSlot(profile.id) != profile.id { errorText = t("src_guest_limit"); return }
        sources[i].profileId = shared ? SourceRecord.everyone : profile.id
        save()
    }

    func toggleFavorite(_ channel: ChannelItem) {
        guard let profile = currentProfile?.id, let i = channels.firstIndex(where: { $0.id == channel.id }) else { return }
        channels[i].favorite.toggle()
        catalog.favorite(profile: profile, id: channel.id, channels[i].favorite)
        rebuildIndex()
        account.changed()
    }

    func markWatched(_ movie: MovieItem) {
        guard let profile = currentProfile?.id, let i = movies.firstIndex(where: { $0.id == movie.id }) else { return }
        movies[i].watched = true
        catalog.watched(profile: profile, id: movie.id)
        rebuildIndex()
    }

    func setProtection(_ item: ChannelItem, hidden: Bool, locked: Bool) {
        guard let source = activeSourceID, let i = channels.firstIndex(where: { $0.id == item.id }) else { return }
        channels[i].hidden = hidden
        channels[i].locked = locked
        catalog.protect(source: source, channel: channels[i])
        rebuildIndex()
    }

    // MARK: Когда обновлять

    func startRefreshLoop() {
        Task { [weak self] in
            while self != nil {
                try? await Task.sleep(nanoseconds: 60_000_000_000)
                guard let self, !Task.isCancelled else { return }
                await self.refreshIfDue(launch: false)
            }
        }
    }

    /// При запуске — только открытый плейлист. Потом, в фоне, — ещё и те, что кто-то открывал.
    func refreshIfDue(launch: Bool = false) async {
        // Ещё ни разу не загруженный плейлист не пропускаем из-за того, что занят другой.
        var waited = 0
        while loading, activeSource != nil, activeSource?.updatedAt == nil, waited < 1200 {
            do { try await Task.sleep(nanoseconds: 500_000_000) } catch { return }
            waited += 1
        }
        guard catalogReady, !loading, currentProfile != nil, playing == nil, playingMovie == nil else { return }
        let now = Date()
        let opened = sourcesForCurrent().filter { source in
            source.enabled && !source.isDemo && !source.url.hasPrefix("/")
                && (source.id == activeSourceID || (!launch && UserDefaults.standard.bool(forKey: "opened." + source.id)))
        }
        for source in opened where due(source, now: now, launch: launch) {
            if wifiOnly {
                let allowed = await Self.onWiFi()
                guard allowed else { refreshStatus = t("awaitWifi"); return }
            }
            // Не чаще раза в час, если источник не отвечает.
            let tried = UserDefaults.standard.double(forKey: "tried." + source.id)
            guard now.timeIntervalSince1970 - tried > 3600 else { continue }
            UserDefaults.standard.set(now.timeIntervalSince1970, forKey: "tried." + source.id)
            // Пустой экран без объяснения хуже ошибки: говорим, почему каналов нет.
            if let problem = await checkAndSave(source), source.id == activeSourceID, channels.isEmpty {
                errorText = source.name + ": " + problem + "\n" + t("see_log")
            }
        }
    }

    private func due(_ source: SourceRecord, now: Date, launch: Bool) -> Bool {
        // Плейлист из аккаунта, который ещё не загружали: берём сразу, как открыли.
        if source.updatedAt == nil && source.id == activeSourceID { return true }
        let last = Date(timeIntervalSince1970: source.updatedAt ?? 0)
        let age = now.timeIntervalSince(last)
        switch source.refreshEvery ?? "auto" {
        case "off": return false
        case "launch": return launch && age > 600
        case "h6": return age > 6 * 3600
        case "h12": return age > 12 * 3600
        default:
            if let every = source.refreshEvery, every.hasPrefix("d"), let days = Double(every.dropFirst()) { return age > days * 86_400 }
        }
        if refreshMode == "manual" { return false }
        if launch && age > 86_400 && UserDefaults.standard.object(forKey: "refreshLaunch") as? Bool != false { return true }
        let calendar = Calendar.current
        switch refreshMode {
        case "weekly":
            return weekSlots.contains { slot in
                let parts = DateComponents(hour: (slot % 1440) / 60, minute: slot % 60, weekday: slot / 1440 + 1)
                guard let previous = calendar.nextDate(after: now, matching: parts, matchingPolicy: .nextTime, direction: .backward) else { return false }
                return previous > last
            }
        case "daily":
            let time = calendar.startOfDay(for: now).addingTimeInterval(Double(refreshMinute) * 60)
            return now >= time && last < time
        default:
            let every = Double(max(refreshHours, 1)) * 3600
            guard guideHour >= 0, refreshHours >= 24 else { return age > every }
            // Выбранный час: ждём его в день, когда подошёл срок.
            let time = calendar.startOfDay(for: now).addingTimeInterval(Double(guideHour) * 3600)
            return now >= time && last < time && age > every - 12 * 3600
        }
    }

    /// Кнопка «Обновить»: открытый плейлист целиком — каналы, фильмы и программа.
    func refreshActive() async {
        guard let source = activeSource else { return }
        refreshStatus = ""
        if let problem = await checkAndSave(source) { errorText = problem }
    }

    func refreshEnabled() async {
        guard !loading, currentProfile != nil else { return }
        let targets = sourcesForCurrent().filter { $0.enabled && !$0.isDemo }
        guard !targets.isEmpty else { refreshStatus = t("needSource"); return }
        if wifiOnly, !(await Self.onWiFi()) { refreshStatus = t("awaitWifi"); return }
        var successes = 0
        refreshStatus = ""
        refreshProgress = 0
        defer { refreshProgress = nil }
        let profile = currentProfile?.id
        for (i, source) in targets.enumerated() {
            guard currentProfile?.id == profile, !Task.isCancelled else { return }
            if await checkAndSave(source) == nil { successes += 1 }
            refreshProgress = Double(i + 1) / Double(targets.count)
        }
        refreshStatus = t("refreshComplete") + " · " + String(successes) + "/" + String(targets.count)
    }

    nonisolated private static func onWiFi() async -> Bool {
        await withCheckedContinuation { result in
            let monitor = NWPathMonitor()
            var answered = false
            monitor.pathUpdateHandler = { path in
                guard !answered else { return }
                answered = true
                monitor.cancel()
                result.resume(returning: path.status == .satisfied && (path.usesInterfaceType(.wifi) || path.usesInterfaceType(.wiredEthernet)))
            }
            monitor.start(queue: DispatchQueue(label: "com.yai.iptv.path"))
        }
    }

    // MARK: Телепрограмма

    func currentProgramme(_ id: String) -> ProgrammeItem? {
        let now = Date().timeIntervalSince1970
        // Если передачи накладываются, сейчас идёт та, что началась позже.
        return guideIndex[id]?.last { $0.start <= now && now < $0.stop }
    }

    func nextProgramme(_ id: String) -> ProgrammeItem? {
        let now = Date().timeIntervalSince1970
        return guideIndex[id]?.first { $0.start > now }
    }

    /// Поправка времени программы для плейлиста, минуты.
    func guideShift(_ source: String) -> Int { UserDefaults.standard.integer(forKey: "guideShift." + source) }
    func setGuideShift(_ source: String, _ minutes: Int) {
        UserDefaults.standard.set(minutes, forKey: "guideShift." + source)
        Task { await reloadGuide() }
    }

    private func shifted(_ items: [ProgrammeItem], _ minutes: Int) -> [ProgrammeItem] {
        guard minutes != 0 else { return items }
        return items.map { item in
            var copy = item
            copy.start += Double(minutes) * 60
            copy.stop += Double(minutes) * 60
            return copy
        }
    }

    /// В памяти только ближайшие сутки и то время, которое открыли в телегиде.
    func reloadGuide() async {
        guard let source = activeSourceID else { return }
        let token = generation, now = Date().timeIntervalSince1970
        let shift = guideShift(source), move = Double(shift) * 60
        var windows = [now - 6 * 3600 - move...now + 24 * 3600 - move]
        if let anchor = guideAnchor?.timeIntervalSince1970, anchor < now - 5 * 3600 || anchor > now + 17 * 3600 {
            windows.append(anchor - 3600 - move...anchor + 7 * 3600 - move)
        }
        let result = await Task.detached(priority: .userInitiated) { [catalog] in
            (catalog.guide(source: source, windows: windows), catalog.guideCount(source: source), catalog.size())
        }.value
        guard token == generation else { return }
        guideIndex = shift == 0 ? result.0 : result.0.mapValues { shifted($0, shift) }
        guideCount = result.1
        guideSize = result.2
        guideRevision = UUID()
    }

    /// Программа вокруг нужного часа: по ней «Спорт» ищет канал матча.
    func guide(around time: Double) async -> [String: [ProgrammeItem]] {
        guard let source = activeSourceID else { return [:] }
        let shift = guideShift(source), move = Double(shift) * 60
        let found = await Task.detached(priority: .userInitiated) { [catalog] in
            catalog.guide(source: source, windows: [time - 3600 - move...time + 7200 - move])
        }.value
        return shift == 0 ? found : found.mapValues { shifted($0, shift) }
    }

    func openGuide(at anchor: Date) async {
        guideAnchor = anchor
        await reloadGuide()
    }

    /// Вся программа канала, с прошлыми днями.
    func schedule(_ channel: ChannelItem) async -> [ProgrammeItem] {
        guard let source = source(of: channel.id)?.id else { return [] }
        let id = channel.id
        let items = await Task.detached(priority: .userInitiated) { [catalog] in catalog.guide(source: source, channel: id) }.value
        return shifted(items, guideShift(source))
    }

    /// Портал отдаёт общую программу только вперёд: прошлые дни канала с архивом спрашиваем, когда его программу открыли.
    func loadPast(_ channel: ChannelItem) async -> Bool {
        guard let source = source(of: channel.id), source.kind == "stalker", source.enabled, channel.catchup else { return false }
        if let asked = pastAsked[channel.id], Date().timeIntervalSince(asked) < 1800 { return false }
        pastAsked[channel.id] = Date()
        let limit = keepDays == 0 ? 14 : max(7, keepDays)
        let days = min(limit, (channel.archiveDays ?? 0) > 0 ? channel.archiveDays! : limit)
        guard let config = try? providerConfig(source),
              let rows = try? await CoreBridge.shared.portalPast(config: config, key: String(channel.id.dropFirst(source.prefix.count)), days: Int32(days)),
              !rows.isEmpty else { pastAsked[channel.id] = nil; return false }
        let id = channel.id, key = source.id
        await Task.detached { [catalog] in
            catalog.add(source: key, programmes: rows.map {
                ProgrammeItem(id: $0.event, channelId: id, title: $0.title, start: Double($0.start), stop: Double($0.stop), detail: $0.detail)
            })
        }.value
        return true
    }

    func refreshGuide(_ id: String) async {
        if guideLoading {
            if !guidePending.contains(id) { guidePending.append(id) }
            return
        }
        guard let source = sources.first(where: { $0.id == id }), source.enabled else { return }
        guideLoading = true
        defer {
            guideLoading = false
            if !guidePending.isEmpty { let next = guidePending.removeFirst(); Task { await refreshGuide(next) } }
        }
        let now = Date().timeIntervalSince1970
        let list: [ChannelItem]
        if id == activeSourceID { list = channels }
        else { list = await Task.detached { [catalog] in catalog.channels(source: id, profile: "") }.value }
        // Старше самого длинного архива не качаем и не храним: иначе база росла бы без пользы.
        let archive = list.lazy.filter(\.catchup).map { ($0.archiveDays ?? 0) > 0 ? $0.archiveDays! : 7 }.max() ?? 0
        // Прошлое храним не меньше недели у всех каналов, дальше — по глубине архива провайдера.
        let past = keepDays == 0 ? min(14, max(7, archive)) : max(7, keepDays)
        let from = now - Double(past) * 86_400, to = now + Double(futureDays) * 86_400
        let writer = GuideWriter(catalog: catalog, source: id)
        var failure = "", portalFilled = Set<String>()
        if source.isDemo {
            writer.rows(rows: Self.demoGuide(list))
        } else {
            let own = source.epgUrls.map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
            let found = (source.foundGuides ?? []).filter { !own.contains($0) }
            // Свои адреса первыми; у Xtream свой адрес заменяет адрес провайдера.
            let urls = source.kind == "xtream" && !own.isEmpty ? own : own + found
            for address in urls {
                let missing = list.filter { !writer.filled.contains($0.id) }
                guard !missing.isEmpty, let file = try? await Self.download(address, agent: source.agent) else { failure = "network"; continue }
                let code = await Task.detached { () -> String in
                    defer { try? FileManager.default.removeItem(at: file) }
                    let targets = missing.map { GuideTarget(id: $0.id, name: $0.name, tvgId: $0.tvgId, tvgName: "", shift: Int32($0.epgShift ?? 0)) }
                    return CoreBridge.shared.xmlGuide(path: file.path, targets: targets, from: Int64(from), to: Int64(to), sink: writer)
                }.value
                if !code.isEmpty { failure = code }
            }
            if source.kind == "stalker", writer.count == 0, let config = try? providerConfig(source) {
                let portal = GuideWriter(catalog: catalog, source: id, prefix: source.prefix)
                failure = (try? await CoreBridge.shared.portalGuide(config: config, from: Int64(from), to: Int64(to), sink: portal)) ?? "network"
                if portal.count > 0 { failure = ""; portalFilled = portal.filled }
            }
            // Дополнительный источник — только каналам, которым провайдер программу не дал.
            if source.reserveGuide == "1" {
                let missing = list.filter { !writer.filled.contains($0.id) && !portalFilled.contains($0.id) }
                if !missing.isEmpty, let file = try? await Self.download(Self.reserveGuide, agent: nil) {
                    let extra = GuideWriter(catalog: catalog, source: id, started: writer.count > 0 || !portalFilled.isEmpty)
                    _ = await Task.detached { () -> String in
                        defer { try? FileManager.default.removeItem(at: file) }
                        let targets = missing.map { GuideTarget(id: $0.id, name: $0.name, tvgId: $0.tvgId, tvgName: "", shift: Int32($0.epgShift ?? 0)) }
                        return CoreBridge.shared.xmlGuide(path: file.path, targets: targets, from: Int64(from), to: Int64(to), sink: extra)
                    }.value
                    if extra.count > 0 { failure = "" }
                }
            }
        }
        await Task.detached { [catalog] in catalog.finishGuide(source: id, before: from) }.value
        if let i = sources.firstIndex(where: { $0.id == id }) {
            if failure.isEmpty || writer.count > 0 { sources[i].guideUpdatedAt = now } else { note(t("guide") + ": " + t("sourceError")) }
            save()
        }
        guard id == activeSourceID else { return }
        await reloadGuide()
        guideOffers.removeAll { $0 == id }
        // Предлагаем дополнительную программу, когда у большинства каналов её нет.
        let covered = channels.lazy.filter { self.guideIndex[$0.id] != nil }.count
        if source.reserveGuide != "1" && covered * 2 < channels.count && !source.isDemo && UserDefaults.standard.object(forKey: "noOffer." + id) == nil { guideOffers.append(id) }
        account.changed()
    }

    nonisolated static let reserveGuide = "https://epgx.net/epg.xml.gz"

    func skipOffer(_ source: SourceRecord) {
        guideOffers.removeAll { $0 == source.id }
        UserDefaults.standard.set(true, forKey: "noOffer." + source.id)
    }

    func setReserve(_ source: SourceRecord, _ on: Bool) {
        guard let i = sources.firstIndex(where: { $0.id == source.id }) else { return }
        sources[i].reserveGuide = on ? "1" : nil
        guideOffers.removeAll { $0 == source.id }
        save()
        if on { Task { await refreshGuide(source.id) } }
    }

    func clearGuide() {
        guard let source = activeSourceID else { return }
        if let i = sources.firstIndex(where: { $0.id == source }) { sources[i].guideUpdatedAt = nil; save() }
        pastAsked = [:]
        Task {
            await Task.detached { [catalog] in catalog.clearGuide(source: source) }.value
            await reloadGuide()
        }
    }

    // MARK: Сериалы

    func episodes(for seriesId: String) -> [EpisodeItem] {
        (episodes[seriesId] ?? []).sorted { ($0.season, $0.number) < ($1.season, $1.number) }
    }

    func loadSeries(_ series: MovieItem) async {
        guard series.series, episodes[series.id]?.isEmpty != false,
              let source = source(of: series.id), source.enabled, source.kind != "m3u" else { return }
        let key = String(series.id.dropFirst(source.prefix.count)).replacingOccurrences(of: "show:", with: "", options: .anchored)
        guard let config = try? providerConfig(source), let answer = try? await CoreBridge.shared.seasons(config: config, key: key),
              let list = try? PlaylistParser.convert(answer, prefix: source.prefix).episodes.values.first else { return }
        episodes[series.id] = list.map { item in
            var copy = item
            copy.seriesId = series.id
            return copy
        }
        cacheEpisodes()
    }

    func cacheEpisodes() {
        let snapshot = episodes, file = fileURL().deletingLastPathComponent().appendingPathComponent("episodes.json")
        episodeQueue.async { try? JSONEncoder().encode(snapshot).write(to: file, options: .atomic) }
    }

    func loadEpisodes() {
        let file = fileURL().deletingLastPathComponent().appendingPathComponent("episodes.json")
        Task {
            let cached = await Task.detached { () -> [String: [EpisodeItem]]? in
                guard let data = try? Data(contentsOf: file) else { return nil }
                return try? JSONDecoder().decode([String: [EpisodeItem]].self, from: data)
            }.value
            episodes.merge(cached ?? [:]) { current, _ in current }
        }
    }

    // MARK: Ссылки

    /// Ссылка от провайдера; ошибка — с понятным кодом.
    func link(_ source: SourceRecord, action: String, id: String, command: String, programme: ProgrammeItem? = nil) async throws -> String {
        let answer = try await CoreBridge.shared.link(config: providerConfig(source), action: action, key: String(id.dropFirst(source.prefix.count)),
            command: command, start: Int64(programme?.start ?? 0), duration: Int64(programme.map { $0.stop - $0.start } ?? 0),
            event: programme?.id.components(separatedBy: "|").last ?? "")
        if answer.hasPrefix("!") { throw SourceFailure.code(String(answer.dropFirst())) }
        return answer
    }

    func human(_ error: Error) -> String {
        if case SourceFailure.code(let code) = error {
            switch code {
            case "auth": return t("auth")
            case "address": return t("badAddress")
            case "network": return t("timeout")
            default: return t("sourceError")
            }
        }
        let ns = error as NSError
        guard ns.domain == NSURLErrorDomain else { return t("sourceError") }
        switch ns.code {
        case NSURLErrorNotConnectedToInternet: return t("offline")
        case NSURLErrorTimedOut: return t("timeout")
        case NSURLErrorUserAuthenticationRequired: return t("auth")
        case NSURLErrorBadURL, NSURLErrorUnsupportedURL, NSURLErrorCannotFindHost: return t("badAddress")
        default: return t("sourceError")
        }
    }

    // MARK: Резервная копия

    func exportSources() -> Data? {
        let mine = sourcesForCurrent().filter { !$0.isDemo }.map { s -> [String: String] in
            var fields = ["name": s.name, "kind": s.kind, "url": s.url, "login": s.login, "password": s.password, "mac": s.mac,
                          "model": s.model, "serial": s.serial, "xmltv": s.epgUrls.joined(separator: ",")]
            fields["deviceId"] = s.deviceId
            fields["deviceId2"] = s.deviceId2
            fields["timezone"] = s.timezone
            fields["signature"] = s.signature
            fields["liveFormat"] = s.liveFormat
            fields["agent"] = s.agent
            fields["refreshEvery"] = s.refreshEvery
            fields["loadLive"] = s.loadLive
            fields["loadMovies"] = s.loadMovies
            fields["loadSeries"] = s.loadSeries
            fields["skipAdult"] = s.skipAdult == true ? "1" : "0"
            fields["excludedGroups"] = s.excludedGroups?.joined(separator: "\n")
            return fields
        }
        return try? JSONSerialization.data(withJSONObject: mine, options: [.prettyPrinted])
    }

    func importSources(_ data: Data) -> String {
        var added = 0
        guard let rows = try? JSONSerialization.jsonObject(with: data) as? [[String: String]], let profile = currentProfile else { return t("fileError") }
        for item in rows {
            guard let address = item["url"], let scheme = URL(string: address)?.scheme?.lowercased(), ["https", "http"].contains(scheme),
                  let kind = item["kind"], ["m3u", "xtream", "stalker"].contains(kind) else { continue }
            var s = SourceRecord.blank(profile: profile.id)
            s.name = item["name"] ?? t("sources")
            s.kind = kind
            s.url = address
            s.login = item["login"] ?? ""
            s.password = item["password"] ?? ""
            s.mac = item["mac"] ?? ""
            s.serial = item["serial"] ?? ""
            s.model = item["model"] ?? "MAG250"
            s.epgUrls = (item["xmltv"] ?? "").split(separator: ",").map(String.init)
            s.deviceId = item["deviceId"]
            s.deviceId2 = item["deviceId2"]
            s.signature = item["signature"]
            s.timezone = item["timezone"]
            s.liveFormat = item["liveFormat"]
            s.agent = item["agent"]
            s.refreshEvery = item["refreshEvery"]
            s.loadLive = item["loadLive"]
            s.loadMovies = item["loadMovies"]
            s.loadSeries = item["loadSeries"]
            s.skipAdult = item["skipAdult"] == "1"
            s.excludedGroups = item["excludedGroups"]?.split(separator: "\n").map(String.init)
            guard sourceIssue(s) == nil else { continue }
            if profile.guest, let slot = guestSlot(profile.id) { ensureGuest(slot); s.profileId = slot }
            sources.append(s)
            added += 1
        }
        save()
        if activeSource == nil, let first = sourcesForCurrent().first(where: \.enabled) {
            activate(first)
            Task { await opening?.value; await refreshActive() }
        }
        return t("importSummary") + " · " + String(added) + "  " + t("notImported") + " · " + String(rows.count - added)
    }

    // MARK: Демо

    func loadDemo() async {
        guard let profile = currentProfile else { return }
        var demo = SourceRecord.blank(profile: profile.id)
        demo.id = "demo-" + profile.id
        demo.name = t("demo")
        demo.url = "demo"
        demo.refreshEvery = "off"
        if let problem = await checkAndSave(demo, open: true) { errorText = problem }
    }

    nonisolated private static func demoFile() throws -> URL {
        let file = FileManager.default.temporaryDirectory.appendingPathComponent("demo-" + UUID().uuidString + ".m3u")
        try demoPlaylist.write(to: file, atomically: true, encoding: .utf8)
        return file
    }

    nonisolated private static func demoGuide(_ channels: [ChannelItem]) -> [GuideRow] {
        let hour = floor(Date().timeIntervalSince1970 / 3600) * 3600
        return channels.flatMap { channel in
            (-6...12).map { offset in
                let start = Int64(hour) + Int64(offset) * 3600
                return GuideRow(channel: channel.id, start: start, stop: start + 3600, title: channel.name + " · " + String(offset + 7), detail: "", event: "")
            }
        }
    }

    nonisolated static let demoPlaylist = """
    #EXTM3U
    #EXTINF:-1 group-title="Эфир",Демо эфир
    https://devstreaming-cdn.apple.com/videos/streaming/examples/img_bipbop_adv_example_fmp4/master.m3u8
    #EXTINF:-1 group-title="Эфир" catchup="shift",Демо архив
    https://devstreaming-cdn.apple.com/videos/streaming/examples/img_bipbop_adv_example_fmp4/master.m3u8?channel=2
    #EXTINF:-1 group-title="Спорт",Демо спорт
    https://devstreaming-cdn.apple.com/videos/streaming/examples/img_bipbop_adv_example_fmp4/master.m3u8?channel=3
    #EXTINF:-1 type="movie" group-title="Фильмы",Демо фильм
    https://devstreaming-cdn.apple.com/videos/streaming/examples/img_bipbop_adv_example_fmp4/master.m3u8?movie=1
    #EXTINF:-1 type="series" group-title="Сериалы",YAiPlayer S01E01
    https://devstreaming-cdn.apple.com/videos/streaming/examples/img_bipbop_adv_example_fmp4/master.m3u8?sample=1
    #EXTINF:-1 type="series" group-title="Сериалы",YAiPlayer S01E02
    https://devstreaming-cdn.apple.com/videos/streaming/examples/img_bipbop_adv_example_fmp4/master.m3u8?sample=2
    #EXTINF:-1 type="series" group-title="Сериалы",YAiPlayer S02E01
    https://devstreaming-cdn.apple.com/videos/streaming/examples/img_bipbop_adv_example_fmp4/master.m3u8?sample=3
    """
}
