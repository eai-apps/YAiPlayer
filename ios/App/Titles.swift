// Copyright (C) 2026 YAi. All rights reserved.
import SwiftUI

/// Описание фильма или сериала из TMDB. Ключ — свой у каждого, хранится только на устройстве.
struct TitleInfo: Codable {
    var name = ""
    var year = ""
    var overview = ""
    var rating = 0.0
    var genres: [String] = []
    var cast: [String] = []
    var director = ""
    var backdrop = ""
    var poster = ""
    var trailer = ""
}

enum TitleFinder {
    static var key: String {
        get { Vault.read("tmdb").map { String(decoding: $0, as: UTF8.self) } ?? "" }
        set { Vault.write("tmdb", newValue.isEmpty ? nil : Data(newValue.utf8)) }
    }

    /// Название для поиска: без года в скобках, меток качества и второго языка.
    static func query(_ name: String) -> (title: String, year: String) {
        let year = name.range(of: #"\((19|20)\d\d\)"#, options: .regularExpression).map { String(name[$0].dropFirst().dropLast()) } ?? ""
        let title = name.replacingOccurrences(of: #"\[[^\]]*\]|\([^)]*\)"#, with: " ", options: .regularExpression)
            .components(separatedBy: " / ")[0].replacingOccurrences(of: #"\s+"#, with: " ", options: .regularExpression)
        return (title.trimmingCharacters(in: .whitespaces), year)
    }

    private static func fetch(_ path: String, _ items: [String: String]) async -> [String: Any]? {
        var parts = URLComponents(string: "https://api.themoviedb.org/3" + path)
        parts?.queryItems = (items.merging(["api_key": key]) { a, _ in a }).map { URLQueryItem(name: $0.key, value: $0.value) }
        guard let url = parts?.url, let (data, answer) = try? await YaiRoutes.shared.data(URLRequest(url: url)), answer.statusCode == 200 else { return nil }
        return try? JSONSerialization.jsonObject(with: data) as? [String: Any]
    }

    /// Без своего ключа описание отдаёт наш сервер (см. SERVER_TITLES.md). Пока он этого не умеет, спрашиваем не чаще раза в сутки.
    private static func ours(_ kind: String, _ title: String, _ year: String, _ language: String, _ place: String, _ catalog: CatalogStore) async -> TitleInfo? {
        let box = UserDefaults.standard, now = Date().timeIntervalSince1970
        guard now - box.double(forKey: "titlesOffAt") > 86_400 else { return nil }
        var parts = URLComponents()
        parts.queryItems = [URLQueryItem(name: "kind", value: kind), URLQueryItem(name: "title", value: title), URLQueryItem(name: "year", value: year), URLQueryItem(name: "language", value: language)]
        do {
            let answer = try await AccountAPI.object("GET", "/v1/titles?" + (parts.percentEncodedQuery ?? ""))
            guard let found = answer["title"] as? [String: Any], let data = try? JSONSerialization.data(withJSONObject: found), let info = try? JSONDecoder().decode(TitleInfo.self, from: data) else { return nil }
            catalog.saveTitle(place, data)
            return info
        } catch {
            if (error as? AccountError)?.status == 404 { box.set(now, forKey: "titlesOffAt") }
            return nil
        }
    }

    static func find(_ item: MovieItem, language: String, catalog: CatalogStore) async -> TitleInfo? {
        guard UserDefaults.standard.object(forKey: "titles") as? Bool != false else { return nil }
        let (title, year) = query(item.name)
        guard !title.isEmpty else { return nil }
        let kind = item.series ? "tv" : "movie", place = [kind, language, title, year].joined(separator: "|")
        if let saved = catalog.title(place), let info = try? JSONDecoder().decode(TitleInfo.self, from: saved) { return info }
        if key.isEmpty { return await ours(kind, title, year, language, place, catalog) }
        var ask = ["query": title, "language": language]
        if !year.isEmpty { ask[item.series ? "first_air_date_year" : "year"] = year }
        var found = await fetch("/search/" + kind, ask)?["results"] as? [[String: Any]] ?? []
        if found.isEmpty && !year.isEmpty { found = await fetch("/search/" + kind, ["query": title, "language": language])?["results"] as? [[String: Any]] ?? [] }
        guard let id = (found.first?["id"] as? NSNumber)?.stringValue,
              let full = await fetch("/\(kind)/" + id, ["language": language, "append_to_response": "credits,videos", "include_video_language": language + ",en"]) else { return nil }
        func names(_ list: Any?) -> [String] { (list as? [[String: Any]] ?? []).compactMap { $0["name"] as? String } }
        let credits = full["credits"] as? [String: Any], crew = credits?["crew"] as? [[String: Any]] ?? []
        let videos = (full["videos"] as? [String: Any])?["results"] as? [[String: Any]] ?? []
        var info = TitleInfo()
        info.name = full[item.series ? "name" : "title"] as? String ?? title
        info.year = String((full[item.series ? "first_air_date" : "release_date"] as? String ?? "").prefix(4))
        info.overview = full["overview"] as? String ?? ""
        info.rating = (full["vote_average"] as? NSNumber)?.doubleValue ?? 0
        info.genres = Array(names(full["genres"]).prefix(3))
        info.cast = Array(names(credits?["cast"]).prefix(8))
        info.director = item.series ? names(full["created_by"]).first ?? "" : crew.first { $0["job"] as? String == "Director" }?["name"] as? String ?? ""
        info.backdrop = full["backdrop_path"] as? String ?? ""
        info.poster = full["poster_path"] as? String ?? ""
        info.trailer = videos.first { $0["site"] as? String == "YouTube" && $0["type"] as? String == "Trailer" }?["key"] as? String ?? ""
        if let data = try? JSONEncoder().encode(info) { catalog.saveTitle(place, data) }
        return info
    }

    static func image(_ path: String, _ size: String) -> URL? { path.isEmpty ? nil : URL(string: "https://image.tmdb.org/t/p/" + size + path) }
}

/// Субтитры с OpenSubtitles: нужны свой ключ и вход, пароль не хранится.
enum SubtitleFinder {
    struct Hit: Identifiable { let id: Int; let name: String; let language: String }

    static var key: String {
        get { Vault.read("opensub").map { String(decoding: $0, as: UTF8.self) } ?? "" }
        set { Vault.write("opensub", newValue.isEmpty ? nil : Data(newValue.utf8)) }
    }
    static var token: String {
        get { Vault.read("opensubToken").map { String(decoding: $0, as: UTF8.self) } ?? "" }
        set { Vault.write("opensubToken", newValue.isEmpty ? nil : Data(newValue.utf8)) }
    }

    private static func request(_ path: String, _ items: [URLQueryItem] = [], body: [String: Any]? = nil) async throws -> [String: Any] {
        var parts = URLComponents(string: "https://api.opensubtitles.com/api/v1" + path)
        if !items.isEmpty { parts?.queryItems = items }
        guard let url = parts?.url else { throw URLError(.badURL) }
        var ask = URLRequest(url: url)
        ask.setValue(key, forHTTPHeaderField: "Api-Key")
        ask.setValue("YAiPlayer v1", forHTTPHeaderField: "User-Agent")
        ask.setValue("application/json", forHTTPHeaderField: "Accept")
        if !token.isEmpty { ask.setValue("Bearer " + token, forHTTPHeaderField: "Authorization") }
        if let body {
            ask.httpMethod = "POST"
            ask.setValue("application/json", forHTTPHeaderField: "Content-Type")
            ask.httpBody = try JSONSerialization.data(withJSONObject: body)
        }
        let (data, answer) = try await URLSession.shared.data(for: ask)
        guard (answer as? HTTPURLResponse)?.statusCode == 200, let object = try JSONSerialization.jsonObject(with: data) as? [String: Any] else { throw URLError(.userAuthenticationRequired) }
        return object
    }

    static func login(_ name: String, _ password: String) async throws {
        token = ""
        token = try await request("/login", body: ["username": name, "password": password])["token"] as? String ?? ""
    }

    static func search(_ title: String, season: Int?, episode: Int?, languages: String) async throws -> [Hit] {
        var items = [URLQueryItem(name: "languages", value: languages), URLQueryItem(name: "query", value: title.lowercased())]
        if let season, let episode { items += [URLQueryItem(name: "season_number", value: String(season)), URLQueryItem(name: "episode_number", value: String(episode))] }
        let rows = try await request("/subtitles", items.sorted { $0.name < $1.name })["data"] as? [[String: Any]] ?? []
        return rows.prefix(30).compactMap { row in
            guard let info = row["attributes"] as? [String: Any], let file = (info["files"] as? [[String: Any]])?.first, let id = (file["file_id"] as? NSNumber)?.intValue else { return nil }
            return Hit(id: id, name: file["file_name"] as? String ?? info["release"] as? String ?? "", language: info["language"] as? String ?? "")
        }
    }

    static func download(_ hit: Hit) async throws -> URL {
        guard let text = try await request("/download", body: ["file_id": hit.id])["link"] as? String, let link = URL(string: text), link.scheme == "https" else { throw URLError(.badServerResponse) }
        let (file, _) = try await URLSession.shared.download(from: link)
        let target = FileManager.default.temporaryDirectory.appendingPathComponent("sub-\(hit.id).srt")
        try? FileManager.default.removeItem(at: target)
        try FileManager.default.moveItem(at: file, to: target)
        return target
    }
}

struct SubtitleSheet: View {
    @EnvironmentObject var store: AppStore
    @Environment(\.dismiss) private var dismiss
    let movie: MovieItem
    let attach: (URL) -> Void
    @State private var hits: [SubtitleFinder.Hit] = []
    @State private var state = "busy"
    @State private var picking = false

    var body: some View {
        NavigationStack {
            List {
                Button { picking = true } label: { Label(store.t("subs_file"), systemImage: "folder") }
                if state == "busy" { ProgressView() }
                if state == "key" { Text(store.t("subs_need_key")).foregroundStyle(store.palette.secondary) }
                if state == "error" { Text(store.t("subs_error")).foregroundStyle(.red) }
                if state == "ready" && hits.isEmpty { Text(store.t("empty")) }
                ForEach(hits) { hit in
                    Button {
                        state = "busy"
                        Task { do { attach(try await SubtitleFinder.download(hit)); dismiss() } catch { state = "error" } }
                    } label: { VStack(alignment: .leading) { Text(hit.name).font(Onest.subheadline); Text(hit.language.uppercased()).font(Onest.caption).foregroundStyle(store.palette.accent) } }
                }
            }
            .scrollContentBackground(.hidden).background(CanvasBackground()).foregroundStyle(store.palette.text)
            .navigationTitle(store.t("subs_find")).navigationBarTitleDisplayMode(.inline)
            .toolbar { Button(store.t("cancel")) { dismiss() } }
            .fileImporter(isPresented: $picking, allowedContentTypes: [.data]) { result in
                guard case .success(let url) = result, ["srt", "vtt", "ass", "ssa", "sub"].contains(url.pathExtension.lowercased()) else { return }
                let scoped = url.startAccessingSecurityScopedResource()
                defer { if scoped { url.stopAccessingSecurityScopedResource() } }
                let copy = FileManager.default.temporaryDirectory.appendingPathComponent("own-" + UUID().uuidString + "." + url.pathExtension)
                if (try? FileManager.default.copyItem(at: url, to: copy)) != nil { attach(copy); dismiss() }
            }
            .task {
                guard !SubtitleFinder.key.isEmpty else { state = "key"; return }
                let episode = store.activeSeries.flatMap { store.episodes[$0.id]?.first { $0.id == movie.id } }
                let title = TitleFinder.query(store.activeSeries?.name ?? movie.name).title
                do { hits = try await SubtitleFinder.search(title, season: episode?.season, episode: episode?.number, languages: Set([store.language, "en"]).sorted().joined(separator: ",")); state = "ready" }
                catch { state = "error" }
            }
        }
    }
}

/// Настройки → Контент и метаданные.
struct TitleSettings: View {
    @EnvironmentObject var store: AppStore
    @AppStorage("titles") private var enabled = true
    @State private var key = ""
    @State private var subsKey = ""
    @State private var login = ""
    @State private var password = ""
    @State private var state = ""
    @State private var saved = ""

    var body: some View {
        Section("TMDB") {
            Toggle(store.t("titles_on"), isOn: $enabled).tint(store.palette.accent)
            SecureField(store.t(TitleFinder.key.isEmpty ? "titles_key" : "titles_key_set"), text: $key).textInputAutocapitalization(.never).autocorrectionDisabled()
            Button(store.t("save")) { TitleFinder.key = key.trimmingCharacters(in: .whitespacesAndNewlines); key = ""; saved = "tmdb" }
            if saved == "tmdb" { Text(store.t("titles_saved")).font(Onest.caption).foregroundStyle(store.palette.accent) }
            Text(store.t("titles_help")).font(Onest.caption).foregroundStyle(store.palette.secondary)
        }
        Section("OpenSubtitles") {
            SecureField(store.t(SubtitleFinder.key.isEmpty ? "titles_key" : "titles_key_set"), text: $subsKey).textInputAutocapitalization(.never).autocorrectionDisabled()
            TextField(store.t("acc_name"), text: $login).textInputAutocapitalization(.never).autocorrectionDisabled()
            SecureField(store.t("acc_password"), text: $password)
            Button(store.t("acc_enter")) {
                if !subsKey.isEmpty { SubtitleFinder.key = subsKey.trimmingCharacters(in: .whitespacesAndNewlines) }
                let name = login, pass = password
                password = ""
                subsKey = ""
                Task { do { try await SubtitleFinder.login(name, pass); state = "titles_saved" } catch { state = "subs_error" } }
            }.disabled(login.isEmpty || password.isEmpty)
            if !state.isEmpty { Text(store.t(state)).font(Onest.caption) }
            Text(store.t("subs_help")).font(Onest.caption).foregroundStyle(store.palette.secondary)
        }
    }
}

/// Страница фильма или сериала: фон, описание, серии по сезонам.
struct SeriesDetail: View {
    @EnvironmentObject var store: AppStore
    let item: MovieItem
    let series: Bool
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL
    @State private var info: TitleInfo?
    @State private var marked = false
    @State private var loading = false
    @State private var season: Int?

    private var current: MovieItem { store.movies.first { $0.id == item.id } ?? item }

    private func launch(_ movie: MovieItem) {
        dismiss()
        Task { try? await Task.sleep(nanoseconds: 450_000_000); await store.launchVideo(movie, episode: series, parent: series ? item : nil) }
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                header
                VStack(alignment: .leading, spacing: 14) {
                    actions
                    let text = info.flatMap { $0.overview.isEmpty ? nil : $0.overview } ?? item.plot
                    if !text.isEmpty { Text(text).font(Onest.body).foregroundStyle(store.palette.text.opacity(0.9)) }
                    if let info, !info.director.isEmpty { fact("title_director", info.director) }
                    if let info, !info.cast.isEmpty { fact("title_cast", info.cast.joined(separator: ", ")) }
                    if series { episodes }
                }.padding(.horizontal, 20)
            }.frame(maxWidth: 820).frame(maxWidth: .infinity).padding(.bottom, 30)
        }
        .foregroundStyle(store.palette.text).background(CanvasBackground())
        .task { if series { loading = true; await store.loadSeries(item); loading = false } }
        .task { info = await TitleFinder.find(item, language: store.language, catalog: store.catalog) }
    }

    private var header: some View {
        HStack(alignment: .bottom, spacing: 16) {
            AsyncImage(url: URL(string: item.poster).flatMap { item.poster.isEmpty ? nil : $0 } ?? TitleFinder.image(info?.poster ?? "", "w342")) { $0.resizable().scaledToFill() } placeholder: {
                ZStack { store.palette.card; Text(String(item.name.prefix(1))).font(Onest.largeTitleB).foregroundStyle(store.palette.accent) }
            }.frame(width: 126, height: 186).clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
            VStack(alignment: .leading, spacing: 7) {
                Text(item.name).font(Onest.title2B).lineLimit(4)
                Text([info?.year ?? "", info?.genres.joined(separator: ", ") ?? ""].filter { !$0.isEmpty }.joined(separator: " · ")).font(Onest.subheadline).foregroundStyle(store.palette.secondary)
                if let rating = info?.rating, rating > 0 { Label(String(format: "%.1f", rating), systemImage: "star.fill").font(Onest.subheadlineB).foregroundStyle(Theme.c(0xFFB95C)) }
                Text(store.groupName(item.group)).font(Onest.caption).foregroundStyle(store.palette.accent)
            }
            Spacer(minLength: 0)
        }
        .padding(20).padding(.top, 90).frame(maxWidth: .infinity, alignment: .leading)
        .background {
            if let url = TitleFinder.image(info?.backdrop ?? "", "w780") {
                AsyncImage(url: url) { $0.resizable().scaledToFill() } placeholder: { Color.clear }
                    .overlay(LinearGradient(colors: [store.palette.bg.opacity(0.15), store.palette.bg], startPoint: .top, endPoint: .bottom)).clipped()
            }
        }
    }

    private var actions: some View {
        FlowLayout(spacing: 10) {
            if series {
                let list = store.episodes(for: item.id)
                let last = UserDefaults.standard.string(forKey: store.episodeKey(item.id))
                let index = list.firstIndex { $0.id == last }
                if let index { Button { launch(store.episodeMovie(list[index], of: item)) } label: { Label(store.t("continue") + " · S\(list[index].season)E\(list[index].number)", systemImage: "play.fill") }.accessibilityIdentifier("resume-episode") }
                if let next = list.dropFirst((index ?? -1) + 1).first { Button { launch(store.episodeMovie(next, of: item)) } label: { Label(store.t("next"), systemImage: "forward.end.fill") }.accessibilityIdentifier("next-episode") }
            } else {
                Button { launch(item) } label: { Label(store.t("watchNow"), systemImage: "play.fill") }.accessibilityIdentifier("play-movie")
            }
            Button { store.toggleFavorite(current) } label: { Label(store.t("favorites"), systemImage: current.favorite ? "heart.fill" : "heart") }.accessibilityIdentifier("movie-favorite").accessibilityAddTraits(current.favorite ? .isSelected : [])
            Button { store.markWatched(item); marked = true } label: { Label(store.t("watched"), systemImage: marked || item.watched ? "checkmark.circle.fill" : "circle") }
                .disabled(marked || item.watched).accessibilityIdentifier("mark-watched")
            if let trailer = info?.trailer, !trailer.isEmpty { Button { if let url = URL(string: "https://www.youtube.com/watch?v=" + trailer) { openURL(url) } } label: { Label(store.t("title_trailer"), systemImage: "film") } }
        }.buttonStyle(GlassChip())
    }

    @ViewBuilder private var episodes: some View {
        let list = store.episodes(for: item.id)
        let seasons = Set(list.map(\.season)).sorted()
        let last = UserDefaults.standard.string(forKey: store.episodeKey(item.id))
        let shown = season ?? list.first { $0.id == last }?.season ?? seasons.first ?? 1
        if loading { ProgressView() } else if list.isEmpty { Text(store.t("empty")).foregroundStyle(store.palette.secondary) }
        if seasons.count > 1 {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack { ForEach(seasons, id: \.self) { number in
                    Button(store.t("season") + " " + String(number)) { season = number }.font(Onest.subheadlineB).foregroundStyle(number == shown ? store.palette.accent : store.palette.text)
                        .padding(.horizontal, 16).frame(height: 44).background { if number == shown { Capsule().fill(store.palette.accent.opacity(0.22)) } }.glass(22)
                        .accessibilityIdentifier("season-\(number)").accessibilityAddTraits(number == shown ? .isSelected : [])
                } }
            }
        } else if let only = seasons.first { Text(store.t("season") + " " + String(only)).font(Onest.headline) }
        LazyVStack(spacing: 8) {
            ForEach(list.filter { $0.season == shown }) { episode in
                Button { launch(store.episodeMovie(episode, of: item)) } label: {
                    HStack(spacing: 12) {
                        Text(String(episode.number)).font(Onest.headlineB).foregroundStyle(store.palette.accent).frame(width: 34)
                        Text(episode.title.isEmpty ? store.t("title_episode", String(episode.number)) : episode.title).font(Onest.subheadline).lineLimit(2).multilineTextAlignment(.leading)
                        Spacer(minLength: 0)
                        Image(systemName: episode.id == last ? "play.circle.fill" : "play.circle").foregroundStyle(store.palette.accent)
                    }.padding(.horizontal, 14).frame(minHeight: 56).glass(18).contentShape(Rectangle())
                }.buttonStyle(.plain).accessibilityIdentifier("episode-\(episode.id)")
            }
        }
    }

    private func fact(_ title: String, _ value: String) -> some View {
        VStack(alignment: .leading, spacing: 3) { Text(store.t(title)).font(Onest.caption).foregroundStyle(store.palette.accent); Text(value).font(Onest.subheadline) }
    }
}
