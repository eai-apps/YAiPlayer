// Copyright (C) 2026 YAi. All rights reserved.
import Foundation
import AVFoundation
import CryptoKit
import SwiftUI

struct DeviceTrack: Identifiable {
    let url: URL
    let album: String
    let artist: String
    var id: String { url.lastPathComponent }
    var movie: MovieItem {
        MovieItem(id: "local:" + id, name: url.deletingPathExtension().lastPathComponent,
                  group: album, url: url.absoluteString, poster: "", plot: artist, series: false, watched: false, position: 0)
    }
}

enum DeviceMedia {
    static func folder() throws -> URL {
        let path = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0].appendingPathComponent("media", isDirectory: true)
        try FileManager.default.createDirectory(at: path, withIntermediateDirectories: true)
        return path
    }

    static func destination(_ file: String) throws -> URL {
        let root = try folder()
        let safe = (file as NSString).lastPathComponent
        guard !safe.isEmpty, safe != ".", safe != ".." else { throw URLError(.badURL) }
        var target = root.appendingPathComponent(safe)
        var suffix = 2
        while FileManager.default.fileExists(atPath: target.path) {
            let path = safe as NSString
            target = root.appendingPathComponent(path.deletingPathExtension + " " + String(suffix) + "." + path.pathExtension)
            suffix += 1
        }
        return target
    }

    static func tracks() async -> [DeviceTrack] {
        guard let root = try? folder(), let files = try? FileManager.default.contentsOfDirectory(at: root, includingPropertiesForKeys: nil, options: [.skipsHiddenFiles]) else { return [] }
        var result: [DeviceTrack] = []
        for url in files.sorted(by: { $0.lastPathComponent.localizedStandardCompare($1.lastPathComponent) == .orderedAscending }) {
            if Task.isCancelled { break }
            let metadata = (try? await AVURLAsset(url: url).load(.commonMetadata)) ?? []
            var artist = ""
            var album = ""
            for field in metadata {
                if field.commonKey == .commonKeyArtist { artist = (try? await field.load(.stringValue)) ?? "" }
                if field.commonKey == .commonKeyAlbumName { album = (try? await field.load(.stringValue)) ?? "" }
            }
            result.append(DeviceTrack(url: url, album: album, artist: artist))
        }
        return result
    }

    static func copy(_ url: URL) throws {
        let scoped = url.startAccessingSecurityScopedResource()
        defer { if scoped { url.stopAccessingSecurityScopedResource() } }
        let target = try destination(url.lastPathComponent)
        try FileManager.default.copyItem(at: url, to: target)
    }
}
