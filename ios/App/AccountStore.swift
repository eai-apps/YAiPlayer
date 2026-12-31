// Copyright (C) 2026 YAi. All rights reserved.
import Foundation

/// Что аккаунт меняет на устройстве и что берёт с него. Сам обмен — в Account.swift.
extension AppStore {
    // MARK: Профили

    var accountProfiles: [Profile] { profiles.filter { $0.serverID != nil }.sorted { ($0.main == true ? 0 : 1, $0.name) < ($1.main == true ? 0 : 1, $1.name) } }

    func applyProfiles(_ rows: [[String: Any]]) {
        var seen = Set<String>()
        for row in rows {
            guard let id = row["id"] as? String else { continue }
            seen.insert(id)
            let name = (row["name"] as? String).flatMap { $0.isEmpty ? nil : $0 } ?? t("profile_new")
            let main = row["isMain"] as? Bool ?? false
            if let i = profiles.firstIndex(where: { $0.serverID == id }) {
                guard profiles[i].name != name || profiles[i].main != main else { continue }
                profiles[i].name = name
                profiles[i].main = main
                if currentProfile?.serverID == id { currentProfile = profiles[i] }
            } else {
                profiles.append(Profile(id: "yai-" + id, name: name, pin: nil, guest: false, color: accountProfiles.count % ProfileAvatar.pairs.count, serverID: id, main: main))
            }
        }
        for profile in profiles { if let id = profile.serverID, !seen.contains(id) { dropProfile(profile) } }
        save()
    }

    /// Выход из аккаунта: его профили и плейлисты уходят с устройства, в аккаунте остаются.
    func dropAccountProfiles() {
        for profile in profiles where profile.serverID != nil { dropProfile(profile) }
        save()
    }

    private func dropProfile(_ profile: Profile) {
        if currentProfile?.id == profile.id { leaveProfile() }
        for source in sources where source.profileId == profile.id { deleteSource(source, tell: false) }
        profiles.removeAll { $0.id == profile.id }
        hiddenProfileIDs.removeAll { $0 == profile.id }
        recentMap[profile.id] = nil
        catalog.forget(profile: profile.id)
    }

    func setPicks(_ profile: String, _ picks: [String]) {
        guard let i = profiles.firstIndex(where: { $0.id == profile }) else { return }
        profiles[i].picks = picks
        if currentProfile?.id == profile {
            currentProfile = profiles[i]
            let mine = sourcesForCurrent().filter(\.enabled)
            if !mine.contains(where: { $0.id == activeSourceID }) { activate(mine.first) }
        }
        save()
    }

    // MARK: Источники

    func removeFromAccount(_ id: String) {
        if let source = sources.first(where: { $0.id == id && $0.rev != nil }) { deleteSource(source, tell: false) }
    }

    func setRevision(_ id: String, _ rev: Int) {
        if let i = sources.firstIndex(where: { $0.id == id }) { sources[i].rev = rev; save() }
    }

    func markSynced(_ id: String, _ rev: Int, _ print: String) {
        if let i = sources.firstIndex(where: { $0.id == id }) { sources[i].rev = rev; sources[i].synced = print; save() }
    }

    /// Ключ пришёл позже плейлистов: их записи читаются заново.
    func forgetRevisions() {
        for i in sources.indices where sources[i].rev != nil { sources[i].rev = 0; sources[i].synced = nil }
        save()
    }

    func setRefresh(_ id: String, _ every: String) {
        if let i = sources.firstIndex(where: { $0.id == id }) { sources[i].refreshEvery = every; save() }
    }

    /// Плейлист из аккаунта. Загружается, когда его откроют; открытый с новым адресом — сразу.
    func putFromAccount(_ source: SourceRecord, reload: Bool) {
        if let i = sources.firstIndex(where: { $0.id == source.id }) { sources[i] = source } else { sources.append(source) }
        if reload, let i = sources.firstIndex(where: { $0.id == source.id }) { sources[i].updatedAt = nil }
        save()
        guard currentProfile != nil, source.enabled else { return }
        if activeSource == nil, sourcesForCurrent().contains(where: { $0.id == source.id }) { activate(source) }
        else if reload && activeSourceID == source.id { Task { await refreshIfDue(launch: true) } }
    }

    // MARK: Правка из кабинета

    private func editKey(_ profile: String, _ source: String) -> String { "edit." + profile + "|" + source }

    func savedEdit(_ profile: String, _ source: String) -> PlaylistEdit {
        UserDefaults.standard.data(forKey: editKey(profile, source)).flatMap { try? JSONDecoder().decode(PlaylistEdit.self, from: $0) } ?? PlaylistEdit()
    }

    func setEdit(_ edit: PlaylistEdit?, profile: String, source: String) {
        let next = edit ?? PlaylistEdit()
        guard next != savedEdit(profile, source) else { return }
        UserDefaults.standard.set(try? JSONEncoder().encode(next), forKey: editKey(profile, source))
        if activeSourceID == source && currentProfile?.id == profile { rebuildIndex() }
    }

    /// Правка, сделанная здесь: сразу видна и уйдёт в аккаунт при ближайшей синхронизации.
    func editHere(_ edit: PlaylistEdit, profile: String, source: String) {
        UserDefaults.standard.set(true, forKey: "editNew." + profile + "|" + source)
        setEdit(edit, profile: profile, source: source)
        account.changed()
    }

    // MARK: Настройки между устройствами

    func ownSettings() -> [String: String] {
        let box = UserDefaults.standard
        var out = ["appearance": appearance, "language": language, "accent": theme, "shell": sharedShell]
        for key in SettingsMerge.keys where out[key] == nil {
            if let value = box.object(forKey: key) { out[key] = (value as? String) ?? (value as? NSNumber)?.stringValue }
        }
        return out
    }

    func applySettings(_ values: [String: String]) {
        guard !values.isEmpty else { return }
        let box = UserDefaults.standard
        for (key, value) in values {
            switch key {
            case "appearance": if ["dark", "light", "system"].contains(value) { appearance = value }
            case "language": if L10n.languages.contains(value) { language = value }
            case "accent": if Theme.names.contains(value) { theme = value }
            case "shell":
                guard ["classic", "vizo", "mate"].contains(value) else { continue }
                sharedShell = value
                if let profile = currentProfile { shell = look(profile.id) }
            case "vizoView", "preferredAudio", "preferredSubs", "subColor", "sportLeagues", "channelOrder": box.set(value, forKey: key)
            default: if let number = Int(value) { box.set(number, forKey: key) }
            }
        }
        save()
        objectWillChange.send()
    }

    // MARK: Личное

    /// Запись в том виде, в каком она ходит между устройствами.
    nonisolated private static func item(_ channel: ChannelItem, _ at: Int64) -> [String: Any] {
        ["t": "LIVE", "rid": channel.rid ?? "", "name": channel.name, "at": at]
    }

    nonisolated private static func item(_ movie: MovieItem, _ at: Int64) -> [String: Any] {
        ["t": movie.series ? "SERIES" : "MOVIE", "rid": movie.rid ?? "", "name": movie.name, "at": at]
    }

    /// То, что смотрят сейчас: фильм или серия с номером.
    private func watchedItem(_ movie: MovieItem, _ at: Int64) -> [String: Any]? {
        if let series = activeSeries, let episode = episodes[series.id]?.first(where: { $0.id == movie.id }) {
            return ["t": "EPISODE", "srid": series.rid ?? "", "sname": series.name, "season": episode.season, "ep": episode.number, "at": at]
        }
        guard let rid = movie.rid, !rid.isEmpty else { return nil }
        return Self.item(movie, at)
    }

    private var stamp: Int64 { Int64(Date().timeIntervalSince1970 * 1000) }

    func noteHistory(_ channel: ChannelItem) {
        guard let profile = currentProfile?.id, let source = source(of: channel.id), channel.rid?.isEmpty == false else { return }
        catalog.mark(profile: profile, source: source.id, kind: "history", item: Self.item(channel, stamp))
        account.changed()
    }

    func noteHistory(_ movie: MovieItem) {
        guard let profile = currentProfile?.id, let source = source(of: movie.id), let item = watchedItem(movie, stamp) else { return }
        catalog.mark(profile: profile, source: source.id, kind: "history", item: item)
    }

    /// Где остановились. Почти досмотренное считается просмотренным.
    func saveProgress(_ movie: MovieItem, position: Double, duration: Double) {
        guard duration > 0, position > 0, let profile = currentProfile?.id, let source = source(of: movie.id), var item = watchedItem(movie, stamp) else { return }
        item["pos"] = Int64(position * 1000)
        item["dur"] = Int64(duration * 1000)
        catalog.mark(profile: profile, source: source.id, kind: "progress", item: item)
        account.changed()
    }

    /// Место, на котором остановились на любом своём устройстве.
    func resumePosition(_ movie: MovieItem) async -> Double? {
        guard let profile = currentProfile?.id, let source = source(of: movie.id), let item = watchedItem(movie, 0) else { return nil }
        let key = AccountMerge.key(item)
        return await Task.detached { [catalog] in
            guard let mark = catalog.marks(profile: profile, source: source.id, kind: "progress").first(where: { AccountMerge.key($0) == key }) else { return nil }
            let position = Double(AccountMerge.number(mark["pos"])) / 1000, duration = Double(AccountMerge.number(mark["dur"])) / 1000
            return duration > 0 && position / duration < 0.97 ? position : 0
        }.value
    }

    private struct Box: @unchecked Sendable { let items: [[String: Any]] }

    func personal(_ kind: String, profile: String, source: SourceRecord) async -> [[String: Any]] {
        let channels = channels, movies = movies
        return await Task.detached { [catalog] in
            guard kind == "favorite" else { return Box(items: catalog.marks(profile: profile, source: source.id, kind: kind)) }
            let marks = catalog.favorites(profile: profile, prefix: source.prefix)
            guard !marks.isEmpty else { return Box(items: []) }
            var out = [[String: Any]]()
            for channel in channels { if let at = marks[channel.id], channel.rid?.isEmpty == false { out.append(Self.item(channel, at)) } }
            for movie in movies { if let at = marks[movie.id], movie.rid?.isEmpty == false { out.append(Self.item(movie, at)) } }
            return Box(items: out.sorted { AccountMerge.at($0) > AccountMerge.at($1) })
        }.value.items
    }

    /// Возвращает ключи того, что нашлось на этом устройстве.
    func applyPersonal(_ kind: String, bring: [[String: Any]], drop: Set<String>, profile: String, source: SourceRecord) -> Set<String> {
        guard !bring.isEmpty || !drop.isEmpty else { return [] }
        if kind != "favorite" {
            for item in bring { catalog.mark(profile: profile, source: source.id, kind: kind, item: item) }
            catalog.unmark(profile: profile, source: source.id, kind: kind, keys: Array(drop))
            Task { await reloadHistory() }
            return Set(bring.map(AccountMerge.key))
        }
        var brought = Set<String>()
        let wanted = Dictionary(bring.map { (AccountMerge.key($0), $0) }, uniquingKeysWith: { a, _ in a })
        let names = Set(bring.compactMap { $0["name"] as? String })
        for i in channels.indices {
            let key = AccountMerge.key(Self.item(channels[i], 0))
            if drop.contains(key) { channels[i].favorite = false; catalog.favorite(profile: profile, id: channels[i].id, false); continue }
            guard let item = wanted[key] ?? (names.contains(channels[i].name) ? bring.first { $0["t"] as? String == "LIVE" && $0["name"] as? String == channels[i].name } : nil) else { continue }
            let found = AccountMerge.key(item)
            guard !brought.contains(found) else { continue }
            channels[i].favorite = true
            catalog.favorite(profile: profile, id: channels[i].id, true, at: Double(AccountMerge.at(item)))
            brought.insert(found)
        }
        if (Array(wanted.keys) + Array(drop)).contains(where: { !$0.hasPrefix("LIVE") }) {
            for i in movies.indices {
                let key = AccountMerge.key(Self.item(movies[i], 0))
                if drop.contains(key) { movies[i].favorite = false; catalog.favorite(profile: profile, id: movies[i].id, false) }
                else if let item = wanted[key] {
                    movies[i].favorite = true
                    catalog.favorite(profile: profile, id: movies[i].id, true, at: Double(AccountMerge.at(item)))
                    brought.insert(key)
                }
            }
        }
        rebuildIndex()
        return brought
    }

    /// Недавние каналы и «Продолжить просмотр» по истории профиля.
    func reloadHistory() async {
        guard let profile = currentProfile?.id, let source = activeSource else { continues = []; return }
        let channels = channels, movies = movies, token = generation
        let result = await Task.detached { [catalog] () -> ([String], [MovieItem]) in
            let history = catalog.marks(profile: profile, source: source.id, kind: "history")
            let progress = catalog.marks(profile: profile, source: source.id, kind: "progress")
            let places = Dictionary(channels.compactMap { c in c.rid.map { ($0, c.id) } }, uniquingKeysWith: { a, _ in a })
            let seen = history.filter { $0["t"] as? String == "LIVE" }.compactMap { ($0["rid"] as? String).flatMap { places[$0] } }
            var wanted = [String: Int]()
            for (i, item) in progress.enumerated() {
                let duration = AccountMerge.number(item["dur"]), position = AccountMerge.number(item["pos"])
                guard duration > 0, Double(position) / Double(duration) < 0.95 else { continue }
                let episode = item["t"] as? String == "EPISODE"
                let key = (episode ? "S" : "M") + (item[episode ? "srid" : "rid"] as? String ?? "")
                if wanted[key] == nil { wanted[key] = i }
            }
            guard !wanted.isEmpty else { return (seen, []) }
            let found = movies.compactMap { movie -> (Int, MovieItem)? in
                guard let rid = movie.rid, let place = wanted[(movie.series ? "S" : "M") + rid] else { return nil }
                return (place, movie)
            }
            return (seen, found.sorted { $0.0 < $1.0 }.prefix(20).map(\.1))
        }.value
        guard token == generation else { return }
        if !result.0.isEmpty {
            let known = Set(result.0)
            recent = result.0 + recent.filter { !known.contains($0) }
            recentMap[profile] = recent
        }
        continues = result.1
    }

    func clearHistory() {
        guard let profile = currentProfile?.id else { return }
        for source in sourcesForCurrent() { catalog.clearMarks(profile: profile, source: source.id) }
        recent = []
        recentMap[profile] = []
        continues = []
        for key in UserDefaults.standard.dictionaryRepresentation().keys where key.hasPrefix("position." + profile + ".") { UserDefaults.standard.removeObject(forKey: key) }
        save()
        account.changed()
    }

    func toggleFavorite(_ movie: MovieItem) {
        guard let profile = currentProfile?.id, let i = movies.firstIndex(where: { $0.id == movie.id }) else { return }
        movies[i].favorite.toggle()
        catalog.favorite(profile: profile, id: movie.id, movies[i].favorite)
        rebuildIndex()
        account.changed()
    }
}
