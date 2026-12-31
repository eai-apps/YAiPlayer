// Copyright (C) 2026 YAi. All rights reserved.
import AVFoundation
import Foundation
import YAiCore

/// Просмотр: каналы, архив, фильмы, таймер сна и предпросмотр.
extension AppStore {
    func positionKey(_ id: String) -> String { "position." + (currentProfile?.id ?? "") + "." + id }
    func episodeKey(_ id: String) -> String { "episode." + (currentProfile?.id ?? "") + "." + id }

    func remember(_ channel: ChannelItem) {
        recent.removeAll { $0 == channel.id }
        recent.insert(channel.id, at: 0)
        if recent.count > 150 { recent = Array(recent.prefix(150)) }
        if let profile = currentProfile?.id { recentMap[profile] = recent }
        noteHistory(channel)
        save()
    }

    /// Последние каналы открытого плейлиста.
    var recentChannels: [ChannelItem] { Array(recent.compactMap { index.byID[$0] }.prefix(50)) }

    // MARK: Канал

    /// [list] — что листает плеер дальше. Не передали — остаётся прежнее, пока плеер открыт.
    func openChannel(_ ch: ChannelItem, programme: ProgrammeItem? = nil, unlocked: Bool = false, from list: [ChannelItem]? = nil) {
        guard !ch.hidden, !hiddenGroups.contains(ch.group) else { return }
        if !unlocked && needsPin(ch) {
            pendingProgramme = programme
            pendingQueue = list
            pendingLocked = ch
            return
        }
        if let list { zapQueue = list.map(\.id) } else if playing == nil { zapQueue = [] }
        let source = source(of: ch.id)
        guard source?.enabled != false else { return }
        let profile = currentProfile?.id
        Task {
            var programme = programme
            if var event = programme {
                let shift = UserDefaults.standard.double(forKey: "archiveOffset") * 60
                event.start += shift
                event.stop += shift
                let days = ch.archiveDays ?? 0
                if !ch.catchup || (days > 0 && Date().timeIntervalSince1970 - event.start > Double(days) * 86_400) {
                    errorText = t("archiveExpired")
                    return
                }
                programme = event
            }
            var selected = ch, stream = ch.url
            if let source, source.kind == "stalker" || (source.kind == "xtream" && programme != nil) {
                do { stream = try await link(source, action: programme == nil ? "live" : "archive", id: ch.id, command: ch.url, programme: programme) }
                catch { errorText = human(error); return }
            } else if let programme {
                let kind = ch.archiveKind ?? ""
                stream = CoreBridge.shared.archive(live: stream, kind: kind.isEmpty ? "SHIFT" : kind, template: ch.archiveTemplate ?? "",
                    start: Int64(programme.start), length: Int64(programme.stop - programme.start), now: Int64(Date().timeIntervalSince1970))
                guard !stream.isEmpty else { errorText = t("archiveExpired"); return }
            }
            guard profile == currentProfile?.id else { return }
            selected.url = stream
            catchupURL = programme == nil ? nil : stream
            catchupTitle = programme?.title
            catchupProgramme = programme
            remember(ch)
            if playing?.url != stream || catchupURL != nil { previewPlayer.pause() }
            playingMovie = nil
            playing = selected
        }
    }

    /// Канал из напоминания: профиль с PIN сам не открываем.
    func openReminder(_ info: [String: String]) {
        guard let id = info["channel"], let source = sources.first(where: { id.hasPrefix($0.prefix) }) else { return }
        if let owner = info["profile"], owner != currentProfile?.id {
            guard let profile = profiles.first(where: { $0.id == owner }), (profile.pin ?? "").isEmpty else { return }
            select(profile)
        }
        if activeSourceID != source.id { activate(source) }
        Task {
            for _ in 0..<50 where !catalogReady || activeSourceID != source.id { try? await Task.sleep(nanoseconds: 100_000_000) }
            if let channel = index.byID[id] { openChannel(channel, from: index.channels) }
        }
    }

    /// Каналы для кнопок «вперёд» и «назад»: закрытые пропускаются.
    func zapList() -> [ChannelItem] {
        let list = zapQueue.isEmpty ? index.channels : zapQueue.compactMap { index.byID[$0] }
        return list.filter { !needsPin($0) }
    }

    func zap(_ delta: Int) {
        guard let current = playing else { return }
        let list = zapList()
        guard list.count > 1, let place = list.firstIndex(where: { $0.id == current.id }) else { return }
        openChannel(list[(place + delta + list.count) % list.count])
    }

    func closePlayer() {
        let watched = playing != nil
        playing = nil
        playingMovie = nil
        catchupURL = nil
        catchupTitle = nil
        catchupProgramme = nil
        cancelSleep()
        sleepDeclined = false
        if watched { returned = UUID() }
        Task { await reloadHistory() }
    }

    /// Заголовки, с которыми надо открыть поток: из плейлиста, портала или от самого источника.
    func streamHeaders() -> [String: String] {
        let id = playing?.id ?? playingMovie?.id ?? ""
        var headers = playing?.headers ?? playingMovie?.headers ?? [:]
        if let source = source(of: id) {
            if headers["User-Agent"] == nil, let agent = source.agent, !agent.isEmpty { headers["User-Agent"] = agent }
            if headers["User-Agent"] == nil, source.kind == "stalker" { headers["User-Agent"] = CoreBridge.shared.portalAgent }
        }
        return headers
    }

    // MARK: Фильмы и серии

    func followingEpisode(_ id: String) -> EpisodeItem? {
        guard let series = activeSeries, let available = episodes[series.id], let current = available.first(where: { $0.id == id }) else { return nil }
        return available.filter { ($0.season, $0.number) > (current.season, current.number) }
            .min { ($0.season, $0.number) < ($1.season, $1.number) }
    }

    func episodeMovie(_ episode: EpisodeItem, of series: MovieItem) -> MovieItem {
        let number = "S" + String(episode.season) + "E" + String(episode.number)
        return MovieItem(id: episode.id, name: series.name + " · " + number + (episode.title.isEmpty ? "" : " " + episode.title), group: series.group, url: episode.url,
                         poster: series.poster, plot: series.plot, series: false, watched: false, position: 0, headers: episode.headers)
    }

    func nextInQueue(after id: String) {
        guard playingMovie?.id == id, !advancing else { return }
        if let series = activeSeries, let next = followingEpisode(id) {
            advancing = true
            Task {
                defer { advancing = false }
                await launchVideo(episodeMovie(next, of: series), episode: true, parent: series, after: id)
            }
        } else if let place = queue.firstIndex(where: { $0.id == id }), place + 1 < queue.count {
            playingMovie = queue[place + 1]
        }
    }

    func launchVideo(_ movie: MovieItem, episode: Bool, parent: MovieItem? = nil, after: String? = nil) async {
        var item = movie
        let profile = currentProfile?.id
        if let source = source(of: movie.id) {
            guard source.enabled else { return }
            if source.kind == "stalker" {
                do { item.url = try await link(source, action: episode ? "episode" : "movie", id: movie.id, command: movie.url) }
                catch { errorText = human(error); return }
            }
        }
        guard profile == currentProfile?.id else { return }
        if let after, playingMovie?.id != after { return }
        if let parent { UserDefaults.standard.set(item.id, forKey: episodeKey(parent.id)) }
        activeSeries = parent
        if let place = await resumePosition(item) { UserDefaults.standard.set(place, forKey: positionKey(item.id)) }
        noteHistory(item)
        playing = nil
        playingMovie = item
    }

    // MARK: Таймер сна

    static let autoSleepChoices = [0, 30, 60, 90, 120, 180]

    func sleepAfter(_ minutes: Int) {
        sleepAuto = false
        sleepDeadline = Date().addingTimeInterval(Double(minutes) * 60)
    }

    func sleepAtEnd() {
        guard let channel = playing, let event = currentProgramme(channel.id) else { return }
        sleepAuto = false
        sleepDeadline = Date(timeIntervalSince1970: event.stop)
    }

    /// Человек сам выключил таймер: до закрытия плеера он больше не включается.
    func declineSleep() { cancelSleep(); sleepDeclined = true }

    func cancelSleep() { sleepDeadline = nil; sleepAuto = false }

    /// Включается сам при каждом просмотре; смена канала начинает отсчёт заново. Поставленный вручную не трогает.
    func startAutoSleep() {
        guard !sleepDeclined, sleepDeadline == nil || sleepAuto else { return }
        let minutes = UserDefaults.standard.integer(forKey: "autoSleep")
        guard minutes > 0 else { return }
        sleepAfter(minutes)
        sleepAuto = true
    }

    // MARK: Предпросмотр

    func canPreview(_ ch: ChannelItem) -> Bool {
        !needsPin(ch) && !ch.hidden && !hiddenGroups.contains(ch.group)
            && !needsSecondEngine(ch.url) && ch.url.lowercased().contains(".m3u8")
            && UserDefaults.standard.string(forKey: "engine") != "vlc" && !UserDefaults.standard.bool(forKey: "eq")
            && !UserDefaults.standard.bool(forKey: "noPreview")
    }

    func startPreview(_ channel: ChannelItem) {
        guard playing == nil && playingMovie == nil && canPreview(channel), let media = URL(string: channel.url) else { return }
        if previewURL != channel.url {
            previewPlayer.replaceCurrentItem(with: AVPlayerItem(asset: Self.asset(media, headers: channel.headers ?? [:])))
            previewURL = channel.url
        }
        previewPlayer.isMuted = true
        previewPlayer.play()
    }

    func pausePreview() { if playing == nil { previewPlayer.pause() } }

    func preparedPlayer(_ stream: String) -> AVPlayer? {
        guard stream == previewURL, previewPlayer.currentItem?.status != .failed else { return nil }
        previewPlayer.isMuted = false
        return previewPlayer
    }

    static func asset(_ url: URL, headers: [String: String]) -> AVURLAsset {
        guard !headers.isEmpty else { return AVURLAsset(url: url) }
        var options: [String: Any] = ["AVURLAssetHTTPHeaderFieldsKey": headers]
        if let agent = headers["User-Agent"] { options[AVURLAssetHTTPUserAgentKey] = agent }
        return AVURLAsset(url: url, options: options)
    }
}
