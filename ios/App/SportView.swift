// Copyright (C) 2026 YAi. All rights reserved.
import SwiftUI
import UserNotifications

struct Match: Identifiable, Sendable {
    struct Team: Sendable { var name: String; var logo: String; var score: String }
    let id: String
    let league: String
    let start: Double
    let state: String
    let clock: String
    let place: String
    let home: Team
    let away: Team
}

/// Расписание матчей ESPN: открытые табло без ключа.
enum Matches {
    static let leagues: [(id: String, name: String)] = [
        ("soccer/ger.1", "Bundesliga"), ("soccer/eng.1", "Premier League"), ("soccer/esp.1", "LaLiga"), ("soccer/ita.1", "Serie A"), ("soccer/fra.1", "Ligue 1"),
        ("soccer/uefa.champions", "Champions League"), ("soccer/uefa.europa", "Europa League"), ("soccer/ger.2", "2. Bundesliga"), ("soccer/ger.dfb_pokal", "DFB-Pokal"),
        ("soccer/tur.1", "Süper Lig"), ("soccer/rus.1", "РПЛ"), ("soccer/uefa.nations", "Nations League"), ("soccer/fifa.world", "World Cup"),
        ("hockey/nhl", "NHL"), ("basketball/nba", "NBA"), ("football/nfl", "NFL"), ("baseball/mlb", "MLB"),
    ]
    static let usual = ["soccer/ger.1", "soccer/eng.1", "soccer/esp.1", "soccer/ita.1", "soccer/uefa.champions", "hockey/nhl", "basketball/nba"]

    static func load(_ league: (id: String, name: String), day: Date) async throws -> [Match] {
        let format = DateFormatter()
        format.locale = Locale(identifier: "en_US_POSIX")
        format.dateFormat = "yyyyMMdd"
        // Сутки табло считаются по времени США: ночные матчи лежат в предыдущем дне. Промежуток дат сервер не принимает.
        var found = [Match](), seen = Set<String>()
        for date in [day, day.addingTimeInterval(-86_400)] {
            guard let url = URL(string: "https://site.api.espn.com/apis/site/v2/sports/" + league.id + "/scoreboard?dates=" + format.string(from: date)) else { continue }
            let (data, answer) = try await URLSession.shared.data(for: URLRequest(url: url, timeoutInterval: 15))
            guard (answer as? HTTPURLResponse)?.statusCode == 200 else { throw URLError(.badServerResponse) }
            found += parse(data, league: league.name).filter { seen.insert($0.id).inserted }
        }
        return found.filter { Calendar.current.isDate(Date(timeIntervalSince1970: $0.start), inSameDayAs: day) }
    }

    static func parse(_ data: Data, league: String) -> [Match] {
        let root = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any]
        return (root?["events"] as? [[String: Any]] ?? []).compactMap { event in
            guard let id = event["id"] as? String, let date = time(event["date"] as? String),
                  let game = (event["competitions"] as? [[String: Any]])?.first, let sides = game["competitors"] as? [[String: Any]], sides.count == 2 else { return nil }
            func team(_ side: String, _ place: Int) -> Match.Team {
                let box = sides.first { $0["homeAway"] as? String == side } ?? sides[place], info = box["team"] as? [String: Any]
                return Match.Team(name: info?["displayName"] as? String ?? "", logo: info?["logo"] as? String ?? "", score: box["score"] as? String ?? "")
            }
            let status = (game["status"] ?? event["status"]) as? [String: Any], type = status?["type"] as? [String: Any]
            return Match(id: league + id, league: league, start: date, state: type?["state"] as? String ?? "pre",
                         clock: type?["shortDetail"] as? String ?? "", place: (game["venue"] as? [String: Any])?["fullName"] as? String ?? "",
                         home: team("home", 0), away: team("away", 1))
        }
    }

    private static func time(_ text: String?) -> Double? {
        guard let text else { return nil }
        let format = DateFormatter()
        format.locale = Locale(identifier: "en_US_POSIX")
        format.timeZone = TimeZone(identifier: "UTC")
        for pattern in ["yyyy-MM-dd'T'HH:mm'Z'", "yyyy-MM-dd'T'HH:mm:ss'Z'"] {
            format.dateFormat = pattern
            if let date = format.date(from: text) { return date.timeIntervalSince1970 }
        }
        return nil
    }

    /// Как команду называют в русской и немецкой программе.
    private static let names: [String: [String]] = [
        "bayern": ["Бавария", "Bayern"], "dortmund": ["Боруссия Д", "Dortmund"], "gladbach": ["Мёнхенгладбах", "Gladbach"], "leverkusen": ["Байер", "Leverkusen"],
        "leipzig": ["Лейпциг", "Leipzig"], "frankfurt": ["Айнтрахт", "Frankfurt"], "stuttgart": ["Штутгарт"], "bremen": ["Вердер", "Bremen"], "wolfsburg": ["Вольфсбург"],
        "freiburg": ["Фрайбург"], "hoffenheim": ["Хоффенхайм"], "mainz": ["Майнц"], "augsburg": ["Аугсбург"], "union berlin": ["Унион"], "hamburg": ["Гамбург", "HSV"], "cologne": ["Кёльн", "Köln"],
        "schalke": ["Шальке"], "hertha": ["Герта"], "manchester united": ["Манчестер Юнайтед", "Man United"], "manchester city": ["Манчестер Сити", "Man City"], "liverpool": ["Ливерпуль"],
        "arsenal": ["Арсенал"], "chelsea": ["Челси"], "tottenham": ["Тоттенхэм"], "newcastle": ["Ньюкасл"], "aston villa": ["Астон Вилла"], "everton": ["Эвертон"], "west ham": ["Вест Хэм"],
        "real madrid": ["Реал Мадрид", "Реал М"], "barcelona": ["Барселона"], "atlético": ["Атлетико"], "sevilla": ["Севилья"], "valencia": ["Валенсия"], "villarreal": ["Вильярреал"], "athletic": ["Атлетик"],
        "real sociedad": ["Реал Сосьедад"], "juventus": ["Ювентус"], "internazionale": ["Интер", "Inter"], "ac milan": ["Милан", "Milan"], "napoli": ["Наполи"], "as roma": ["Рома"], "lazio": ["Лацио"], "atalanta": ["Аталанта"],
        "paris saint": ["ПСЖ", "PSG"], "marseille": ["Марсель"], "monaco": ["Монако"], "lyon": ["Лион"], "benfica": ["Бенфика"], "porto": ["Порту"], "ajax": ["Аякс"], "psv": ["ПСВ"], "celtic": ["Селтик"],
        "galatasaray": ["Галатасарай"], "fenerbah": ["Фенербахче"], "besiktas": ["Бешикташ", "Beşiktaş"], "shakhtar": ["Шахтёр", "Шахтар"], "dynamo k": ["Динамо Киев", "Динамо Київ"], "zenit": ["Зенит"], "spartak": ["Спартак"], "cska": ["ЦСКА"],
        "lokomotiv": ["Локомотив"], "germany": ["Германия", "Deutschland", "Німеччина"], "spain": ["Испания", "Spanien"], "france": ["Франция", "Frankreich"], "italy": ["Италия", "Italien"], "england": ["Англия"], "portugal": ["Португалия"],
        "netherlands": ["Нидерланды", "Niederlande"], "ukraine": ["Украина", "Україна"], "poland": ["Польша", "Polen"], "croatia": ["Хорватия", "Kroatien"],
    ]

    static func words(_ team: String) -> [String] {
        let low = team.lowercased()
        return [team] + names.filter { low.contains($0.key) }.flatMap(\.value)
    }

    /// Каналы, в программе которых в это время названы обе команды; если таких нет — хотя бы одна.
    static func channels(_ match: Match, index: CatalogIndex, guide: [String: [ProgrammeItem]]) -> [ChannelItem] {
        let home = words(match.home.name), away = words(match.away.name)
        var both = [ChannelItem](), one = [ChannelItem]()
        for channel in index.channels {
            guard let events = guide[channel.id] else { continue }
            var found = 0
            for event in events where event.start < match.start + 5400 && event.stop > match.start + 600 {
                let text = event.title + " " + event.detail
                let a = home.contains { text.localizedCaseInsensitiveContains($0) }, b = away.contains { text.localizedCaseInsensitiveContains($0) }
                found = max(found, (a ? 1 : 0) + (b ? 1 : 0))
            }
            if found == 2 { both.append(channel) } else if found == 1 { one.append(channel) }
        }
        return both.isEmpty ? one : both
    }
}

/// Строка таблицы лиги.
struct Standing: Identifiable, Sendable { let id: String; let group: String; let name: String; let logo: String; let values: [String] }

extension Matches {
    /// Футбол — игры, разница, очки; американские лиги — победы, поражения, процент.
    static func table(_ league: String) async throws -> (heads: [String], rows: [Standing]) {
        guard let url = URL(string: "https://site.api.espn.com/apis/v2/sports/" + league + "/standings") else { return ([], []) }
        let (data, answer) = try await URLSession.shared.data(for: URLRequest(url: url, timeoutInterval: 15))
        guard (answer as? HTTPURLResponse)?.statusCode == 200 else { throw URLError(.badServerResponse) }
        return parseTable(data, soccer: league.hasPrefix("soccer"))
    }

    static func parseTable(_ data: Data, soccer: Bool) -> (heads: [String], rows: [Standing]) {
        let root = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] ?? [:]
        let wanted = soccer ? ["gamesPlayed", "pointDifferential", "points"] : ["wins", "losses", "points"]
        var rows = [Standing]()
        func walk(_ node: [String: Any]) {
            for entry in (node["standings"] as? [String: Any])?["entries"] as? [[String: Any]] ?? [] {
                let team = entry["team"] as? [String: Any], stats = entry["stats"] as? [[String: Any]] ?? []
                func value(_ name: String) -> String { stats.first { $0["name"] as? String == name }?["displayValue"] as? String ?? "–" }
                let group = node["name"] as? String ?? ""
                rows.append(Standing(id: group + (team?["displayName"] as? String ?? String(rows.count)), group: group, name: team?["displayName"] as? String ?? "",
                                     logo: (team?["logos"] as? [[String: Any]])?.first?["href"] as? String ?? "", values: wanted.map(value)))
            }
            for child in node["children"] as? [[String: Any]] ?? [] { walk(child) }
        }
        walk(root)
        return (soccer ? ["table_played", "table_diff", "table_points"] : ["table_wins", "table_losses", "table_points"], rows)
    }
}

private struct LeagueTable: View {
    @EnvironmentObject var store: AppStore
    let league: (id: String, name: String)
    @State private var heads = [String]()
    @State private var rows: [Standing]?

    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 6) {
                if let rows {
                    if rows.isEmpty { Text(store.t("table_none")).foregroundStyle(store.palette.secondary) }
                    ForEach(Array(rows.enumerated()), id: \.element.id) { i, row in
                        if i == 0 || rows[i - 1].group != row.group {
                            HStack { Text(row.group).font(Onest.headline).foregroundStyle(store.palette.accent).lineLimit(1); Spacer(); ForEach(heads, id: \.self) { Text(store.t($0)).font(Onest.captionB).foregroundStyle(store.palette.secondary).frame(width: 40) } }.padding(.top, 10)
                        }
                        HStack(spacing: 10) {
                            Text(String(i - (rows.firstIndex { $0.group == row.group } ?? 0) + 1)).font(Onest.captionB).frame(width: 22)
                            AsyncImage(url: URL(string: row.logo)) { $0.resizable().scaledToFit() } placeholder: { Image(systemName: "shield") }.frame(width: 24, height: 24)
                            Text(row.name).font(Onest.subheadlineB).lineLimit(1)
                            Spacer(minLength: 4)
                            ForEach(Array(row.values.enumerated()), id: \.offset) { Text($1).font(Onest.subheadline.monospacedDigit()).frame(width: 40) }
                        }.padding(.horizontal, 10).frame(minHeight: 40).glass(12)
                    }
                } else { ProgressView().frame(maxWidth: .infinity) }
            }.padding()
        }
        .foregroundStyle(store.palette.text).background(CanvasBackground()).navigationTitle(league.name).navigationBarTitleDisplayMode(.inline)
        .task { let found = try? await Matches.table(league.id); heads = found?.heads ?? []; rows = found?.rows ?? [] }
    }
}

/// «Спорт»: матчи дня по лигам и спортивные каналы плейлиста.
struct SportView: View {
    @EnvironmentObject var store: AppStore
    @State private var channels = false
    @State private var day = Calendar.current.startOfDay(for: Date())
    @State private var matches = [Match]()
    @State private var loading = false
    @State private var failed = false
    @State private var picking = false
    @State private var opened: Match?
    @AppStorage("sportLeagues") private var chosen = Matches.usual.joined(separator: ",")

    private var picked: Set<String> { Set(chosen.split(separator: ",").map(String.init)) }

    var body: some View {
        VStack(spacing: 0) {
            Picker(store.t("sport"), selection: $channels) {
                Text(store.t("sport_matches")).tag(false)
                Text(store.t("mate_channels")).tag(true)
            }.pickerStyle(.segmented).padding(.horizontal).padding(.vertical, 8).accessibilityIdentifier("sport-mode")
            if channels { ChannelCollection(mode: "sport") } else { calendar }
        }
        .foregroundStyle(store.palette.text).background(CanvasBackground()).navigationTitle(store.t("sport")).navigationBarTitleDisplayMode(.inline)
        .toolbar { Button { picking = true } label: { Image(systemName: "line.3.horizontal.decrease.circle") }.accessibilityLabel(store.t("sport_leagues")).accessibilityIdentifier("sport-leagues") }
        .sheet(isPresented: $picking) { leagues }
        .sheet(item: $opened) { MatchView(match: $0).environmentObject(store) }
    }

    private var calendar: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                ScrollViewReader { proxy in ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(-3..<8, id: \.self) { shift in
                            let date = Calendar.current.date(byAdding: .day, value: shift, to: Calendar.current.startOfDay(for: Date())) ?? Date()
                            Button { day = date } label: {
                                Text(shift == 0 ? store.t("sport_today") : date.formatted(.dateTime.weekday(.abbreviated).day().month(.abbreviated).locale(Locale(identifier: store.language))))
                                    .font(Onest.subheadlineB).padding(.horizontal, 14).frame(height: 38)
                                    .foregroundStyle(day == date ? Theme.onAccent : store.palette.text)
                                    .background(day == date ? store.palette.accent : .clear, in: Capsule()).glass(19)
                            }.id(shift).accessibilityIdentifier("sport-day-\(shift)").accessibilityAddTraits(day == date ? .isSelected : [])
                        }
                    }.padding(.horizontal)
                }.onAppear { proxy.scrollTo(0, anchor: .center) } }
                if loading { ProgressView().frame(maxWidth: .infinity) }
                if !loading && matches.isEmpty { Text(store.t(failed ? "acc_error_network" : "sport_none")).foregroundStyle(store.palette.secondary).padding(.horizontal) }
                ForEach(Matches.leagues.filter { league in matches.contains { $0.league == league.name } }, id: \.id) { league in
                    NavigationLink { LeagueTable(league: league) } label: {
                        HStack { Text(league.name).font(Onest.headline); Text(store.t("table")).font(Onest.caption).foregroundStyle(store.palette.secondary); Image(systemName: "chevron.right").font(.system(size: 12)) }.foregroundStyle(store.palette.accent).padding(.horizontal)
                    }.accessibilityIdentifier("league-table")
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 320), spacing: 10)], spacing: 10) {
                        ForEach(matches.filter { $0.league == league.name }) { match in
                            Button { opened = match } label: { MatchCard(match: match) }.accessibilityIdentifier("match")
                        }
                    }.padding(.horizontal)
                }
            }.buttonStyle(.plain).padding(.vertical, 8)
        }
        .refreshable { await load() }
        .task(id: chosen + String(day.timeIntervalSince1970)) {
            matches = []
            await load()
            while !Task.isCancelled {
                do { try await Task.sleep(nanoseconds: 60_000_000_000) } catch { return }
                if matches.contains(where: { $0.state == "in" }) { await load() }
            }
        }
    }

    private func load() async {
        loading = matches.isEmpty
        let day = day, list = Matches.leagues.filter { picked.contains($0.id) }
        var all = [Match](), errors = 0
        await withTaskGroup(of: [Match]?.self) { group in
            for league in list { group.addTask { try? await Matches.load(league, day: day) } }
            for await part in group { if let part { all += part } else { errors += 1 } }
        }
        guard !Task.isCancelled else { return }
        failed = !list.isEmpty && errors == list.count
        if !failed { matches = all.sorted { $0.start < $1.start } }
        loading = false
    }

    private var leagues: some View {
        NavigationStack {
            List(Matches.leagues, id: \.id) { league in
                Toggle(league.name, isOn: Binding(get: { picked.contains(league.id) }, set: { on in
                    var next = picked
                    if on { next.insert(league.id) } else { next.remove(league.id) }
                    chosen = Matches.leagues.map(\.id).filter(next.contains).joined(separator: ",")
                })).tint(store.palette.accent)
            }.scrollContentBackground(.hidden).background(CanvasBackground()).navigationTitle(store.t("sport_leagues")).navigationBarTitleDisplayMode(.inline).toolbar { Button(store.t("sport_done")) { picking = false } }
        }
    }
}

private struct MatchCard: View {
    @EnvironmentObject var store: AppStore
    let match: Match
    var body: some View {
        HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 8) { side(match.home); side(match.away) }
            Spacer(minLength: 6)
            VStack(alignment: .trailing, spacing: 4) {
                Text(Date(timeIntervalSince1970: match.start).shown(date: .omitted, time: .shortened)).font(Onest.subheadlineB)
                if match.state != "pre" {
                    Text(match.state == "in" ? match.clock : store.t("sport_over")).font(Onest.captionB).foregroundStyle(match.state == "in" ? store.palette.accent : store.palette.secondary)
                }
            }
        }.padding(14).frame(maxWidth: .infinity).glass(18).neon(match.state == "in", 18).accessibilityElement(children: .combine)
    }

    private func side(_ team: Match.Team) -> some View {
        HStack(spacing: 10) {
            AsyncImage(url: URL(string: team.logo)) { $0.resizable().scaledToFit() } placeholder: { Image(systemName: "shield").foregroundStyle(store.palette.secondary) }.frame(width: 26, height: 26)
            Text(team.name).font(Onest.subheadlineB).lineLimit(1)
            Spacer(minLength: 4)
            if match.state != "pre" { Text(team.score).font(Onest.headline.monospacedDigit()) }
        }
    }
}

/// Матч и каналы плейлиста, где он идёт.
private struct MatchView: View {
    @EnvironmentObject var store: AppStore
    @Environment(\.dismiss) private var dismiss
    let match: Match
    @State private var channels: [ChannelItem]?
    @State private var reminded = false
    @AppStorage("remindBefore") private var remindBefore = 5

    private func remind() async {
        let center = UNUserNotificationCenter.current(), id = "match" + match.id
        if reminded { center.removePendingNotificationRequests(withIdentifiers: [id]); reminded = false; return }
        guard (try? await center.requestAuthorization(options: [.alert, .sound])) == true else { return }
        let message = UNMutableNotificationContent()
        message.title = match.home.name + " – " + match.away.name
        message.body = match.league + " · " + Date(timeIntervalSince1970: match.start).shown(date: .omitted, time: .shortened)
        message.sound = .default
        if let channel = channels?.first { message.userInfo = ["channel": channel.id, "profile": store.currentProfile?.id ?? ""] }
        let wait = max(2, match.start - Double(remindBefore) * 60 - Date().timeIntervalSince1970)
        reminded = (try? await center.add(UNNotificationRequest(identifier: id, content: message, trigger: UNTimeIntervalNotificationTrigger(timeInterval: wait, repeats: false)))) != nil
    }


    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    MatchCard(match: match)
                    if !match.place.isEmpty { Label(match.place, systemImage: "mappin.and.ellipse").font(Onest.subheadline).foregroundStyle(store.palette.secondary) }
                    if match.state == "pre" && match.start > Date().timeIntervalSince1970 {
                        Button { Task { await remind() } } label: { Label(store.t(reminded ? "sport_reminded" : "sport_remind"), systemImage: reminded ? "bell.fill" : "bell") }.buttonStyle(GlassChip())
                    }
                    Text(store.t("sport_where")).font(Onest.headline)
                    if let channels {
                        if channels.isEmpty { Text(store.t("sport_nowhere")).font(Onest.subheadline).foregroundStyle(store.palette.secondary) }
                        ForEach(channels.prefix(40)) { channel in
                            Button { dismiss(); store.openChannel(channel) } label: {
                                HStack(spacing: 12) { ChannelLogo(channel: channel, width: 48, height: 36); Text(channel.name).font(Onest.subheadlineB); Spacer(); Image(systemName: "play.fill").foregroundStyle(store.palette.accent) }
                                    .padding(12).glass(16)
                            }.buttonStyle(.plain)
                        }
                    } else { ProgressView() }
                }.padding()
            }
            .foregroundStyle(store.palette.text).background(CanvasBackground()).navigationTitle(match.league).navigationBarTitleDisplayMode(.inline)
            .toolbar { Button(store.t("sport_done")) { dismiss() } }
        }
        .task {
            let mark = "match" + self.match.id
            reminded = await UNUserNotificationCenter.current().pendingNotificationRequests().contains { $0.identifier == mark }
            let index = store.index, match = match, guide = await store.guide(around: match.start)
            channels = await Task.detached(priority: .userInitiated) { Matches.channels(match, index: index, guide: guide) }.value
        }
    }
}
