// Copyright (C) 2026 YAi. All rights reserved.
import Foundation

struct Profile: Codable, Identifiable, Hashable {
    var id: String
    var name: String
    var pin: String?
    var guest: Bool
    /// Цвет + значок × 100, как на Android.
    var color: Int? = nil
    /// Профиль аккаунта: его номер на сервере. Пусто — профиль живёт только здесь.
    var serverID: String? = nil
    var main: Bool? = nil
    /// Источники других профилей, которые этот подпрофиль показывает.
    var picks: [String]? = nil

    /// У каждого гостя один плейлист или портал; второй получает следующий гость.
    static let guests = ["guest", "guest-2", "guest-3", "guest-4"]
    static let home = "home"
}

struct SourceRecord: Codable, Identifiable, Hashable {
    /// Плейлист без хозяина виден всем профилям.
    static let everyone = "*"

    var id: String
    var profileId: String
    var name: String
    var kind: String
    var url: String
    var login: String
    var password: String
    var mac: String
    var serial: String
    var model: String
    var enabled: Bool
    var refreshOnLaunch: Bool
    var epgUrls: [String]
    var excludedGroups: [String]? = nil
    var skipAdult: Bool? = nil
    var deviceId: String? = nil
    var deviceId2: String? = nil
    var signature: String? = nil
    var timezone: String? = nil
    var portalLanguage: String? = nil
    var liveFormat: String? = nil
    var agent: String? = nil
    /// auto, off, launch, h6, h12, d3, d7
    var refreshEvery: String? = nil
    /// now, later, off
    var loadLive: String? = nil
    var loadMovies: String? = nil
    var loadSeries: String? = nil
    /// Категории эфира в порядке провайдера.
    var groupOrder: [String]? = nil
    /// Адреса программы из шапки плейлиста или от провайдера.
    var foundGuides: [String]? = nil
    var updatedAt: Double? = nil
    var guideUpdatedAt: Double? = nil
    var expiresAt: Double? = nil
    /// Запись аккаунта: какая правка сервера известна и что в ней было.
    var rev: Int? = nil
    var synced: String? = nil
    var editedAt: Double? = nil
    /// Дополнительная программа, если у провайдера её нет: "1" — брать.
    var reserveGuide: String? = nil

    var isDemo: Bool { url == "demo" }
    var shared: Bool { profileId == Self.everyone }
    /// Все ключи источника начинаются с этого.
    var prefix: String { id + "|" }

    static func blank(profile: String) -> SourceRecord {
        SourceRecord(id: UUID().uuidString, profileId: profile, name: "", kind: "m3u", url: "", login: "", password: "",
                     mac: "", serial: "", model: "MAG250", enabled: true, refreshOnLaunch: true, epgUrls: [])
    }

    /// Только то, от чего зависит ответ провайдера: смена имени или расписания проверку не сбрасывает.
    var connection: [String] {
        [kind, url, login, password, mac, serial, model, deviceId ?? "", deviceId2 ?? "", signature ?? "",
         timezone ?? "", liveFormat ?? "", agent ?? "", loadLive ?? "", loadMovies ?? "", loadSeries ?? ""]
    }
}

struct ChannelItem: Codable, Identifiable, Hashable {
    var id: String
    var name: String
    var group: String
    var url: String
    var logo: String
    var tvgId: String
    var catchup: Bool
    var favorite: Bool
    var hidden: Bool
    var locked: Bool
    var archiveKind: String? = nil
    var archiveTemplate: String? = nil
    var archiveDays: Int? = nil
    var headers: [String: String]? = nil
    var epgShift: Int? = nil
    var number: Int? = nil
    /// Ключ канала, общий для всех устройств, и ключ категории у провайдера.
    var rid: String? = nil
    var cat: String? = nil
    /// Без ключа категория узнаётся по названию.
    var ownCat: String { (cat ?? "").isEmpty ? group : cat! }
}

struct MovieItem: Codable, Identifiable, Hashable {
    var id: String
    var name: String
    var group: String
    var url: String
    var poster: String
    var plot: String
    var series: Bool
    var watched: Bool
    var position: Double
    var headers: [String: String]? = nil
    var rid: String? = nil
    var favorite: Bool = false
}

struct EpisodeItem: Codable, Identifiable, Hashable {
    var id: String
    var seriesId: String
    var season: Int
    var number: Int
    var title: String
    var url: String
    var headers: [String: String]? = nil
}

struct ProgrammeItem: Codable, Identifiable, Hashable {
    var id: String
    var channelId: String
    var title: String
    var start: Double
    var stop: Double
    var detail: String
}

struct AppSnapshot: Codable {
    var profiles: [Profile]
    var sources: [SourceRecord]
    var recent: [String: [String]]
    var language: String
    var theme: String
    var appearance: String
    var shell: String
    var mode: String
    var wifiOnly: Bool
    var keepDays: Int
    var hiddenGroups: [String]
    var refreshHours: Int?
    var parentalHash: String?
    var lockedGroups: [String]?
}
