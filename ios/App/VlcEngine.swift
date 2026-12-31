// Copyright (C) 2026 YAi. All rights reserved.
import AVFoundation
import CoreMedia
import SwiftUI
import UIKit
import YAiCore

import MobileVLCKit

enum VlcEngine {
    static var available: Bool {
        true
    }
}

/// Вид субтитров: размер, цвет и подложка, одинаково для обоих движков.
enum SubtitleLook {
    static let colors: [(String, Int, [Double])] = [("white", 0xFFFFFF, [1, 1, 1, 1]), ("yellow", 0xFFE14D, [1, 1, 0.88, 0.30]), ("mint", 0x52DBC8, [1, 0.32, 0.86, 0.78])]
    private static var size: Int { let saved = UserDefaults.standard.integer(forKey: "subSize"); return saved == 0 ? 100 : saved }
    private static var color: (String, Int, [Double]) { colors.first { $0.0 == UserDefaults.standard.string(forKey: "subColor") } ?? colors[0] }
    private static var back: Bool { UserDefaults.standard.bool(forKey: "subBack") }

    static var vlc: [String] {
        ["--sub-text-scale=" + String(size), "--freetype-color=" + String(color.1), "--freetype-background-opacity=" + (back ? "160" : "0")]
    }

    static func apply(_ item: AVPlayerItem) {
        var look: [String: Any] = [kCMTextMarkupAttribute_RelativeFontSize as String: size, kCMTextMarkupAttribute_ForegroundColorARGB as String: color.2]
        if back { look[kCMTextMarkupAttribute_CharacterBackgroundColorARGB as String] = [0.63, 0, 0, 0] }
        item.textStyleRules = AVTextStyleRule(textMarkupAttributes: look).map { [$0] }
    }
}

final class VlcBox {
    var player: VLCMediaPlayer?

    var elapsed: Double {
        if let player { return Double(player.time.intValue) / 1000 }
        return 0
    }

    var videoReady: Bool {
        if let player { return player.isPlaying && player.videoSize.width > 0 && elapsed > 0.4 }
        return false
    }

    var duration: Double {
        guard let media = player?.media else { return 0 }
        return max(0, Double(media.length.intValue) / 1000)
    }
    var failed: Bool { player?.state == .error }
    var ended: Bool { player?.state == .ended }
    var running: Bool { player?.isPlaying == true }
    var audioName: String? {
        guard let player, let names = player.audioTrackNames as? [String],
              let ids = player.audioTrackIndexes as? [NSNumber],
              let i = ids.firstIndex(where: { $0.int32Value == player.currentAudioTrackIndex }), names.indices.contains(i) else { return nil }
        return names[i]
    }
    var subtitleName: String? {
        guard let player, let names = player.videoSubTitlesNames as? [String],
              let ids = player.videoSubTitlesIndexes as? [NSNumber],
              let i = ids.firstIndex(where: { $0.int32Value == player.currentVideoSubTitleIndex }), names.indices.contains(i) else { return nil }
        return names[i]
    }

    var compression = false
    var hasSelectedAudio: Bool { (player?.currentAudioTrackIndex ?? -1) >= 0 }
    var videoSize: CGSize { player?.videoSize ?? .zero }

    func stretch(_ wide: Bool) { if let player { YAiPlayerWide(player, wide) } }
    func record(_ folder: String?) { if let player { YAiPlayerRecord(player, folder) } }

    /// Внешний файл субтитров.
    func subtitles(_ file: URL) { player?.addPlaybackSlave(file, type: .subtitle, enforce: true) }
    func speed(_ value: Float) { player?.rate = value }

    func applyTone() {
        guard let player else { return }
        let d = UserDefaults.standard
        let trim = (0..<10).map { String(d.double(forKey: "toneBand" + String($0))) }.joined(separator: ",")
        let curve = CoreBridge.shared.tone(profile: d.string(forKey: "toneProfile") ?? "",
            bass: d.double(forKey: "low"), mid: d.double(forKey: "mid"), treble: d.double(forKey: "high"),
            voice: d.bool(forKey: "clarity"), adjustments: trim)
        let values = (0..<11).map { curve.get(index: Int32($0)) }
        values.withUnsafeBufferPointer { YAiPlayerTone(player, d.bool(forKey: "eq"), $0.baseAddress) }
    }

    func seek(_ seconds: Double) {
        guard seconds >= 0, seconds < 2147483 else { return }
        player?.time = VLCTime(int: Int32(seconds * 1000))
    }

    func play() {
        player?.play()
    }

    func pause() {
        player?.pause()
    }

    func toggle() {
        guard let player else { return }
        if player.isPlaying { player.pause() } else { player.play() }
    }

    func stop() {
        player?.stop()
    }

    func prefer(audio: String, subtitles: String) {
        guard let player else { return }
        let aliases = ["ru":["рус","russian","rus","[ru]"], "uk":["укр","ukrain","ukr","[uk]"],
                       "en":["english","eng","англ","[en]"], "de":["deutsch","german","немец","deu","[de]"]]
        func match(_ language: String, _ names: [Any]?, _ ids: [Any]?) -> Int32? {
            guard let tokens = aliases[language], let titles = names as? [String], let numbers = ids as? [NSNumber] else { return nil }
            for (name, value) in zip(titles, numbers) where value.int32Value >= 0 {
                if tokens.contains(where: { name.localizedCaseInsensitiveContains($0) }) { return value.int32Value }
            }
            return nil
        }
        if let id = match(audio, player.audioTrackNames, player.audioTrackIndexes) { player.currentAudioTrackIndex = id }
        if subtitles == "off" { player.currentVideoSubTitleIndex = -1 }
        else if let id = match(subtitles, player.videoSubTitlesNames, player.videoSubTitlesIndexes) { player.currentVideoSubTitleIndex = id }
    }

    func cycleAudio() {
        guard let player else { return }
        let indexes = player.audioTrackIndexes.compactMap { ($0 as? NSNumber)?.intValue }
        guard !indexes.isEmpty else { return }
        let current = Int(player.currentAudioTrackIndex)
        let next = indexes.firstIndex(of: current).map { indexes[($0 + 1) % indexes.count] } ?? indexes[0]
        player.currentAudioTrackIndex = Int32(next)
    }

    func cycleSubs() {
        guard let player else { return }
        let indexes = player.videoSubTitlesIndexes.compactMap { ($0 as? NSNumber)?.intValue }
        guard !indexes.isEmpty else { return }
        let current = Int(player.currentVideoSubTitleIndex)
        if let i = indexes.firstIndex(of: current), i + 1 < indexes.count {
            player.currentVideoSubTitleIndex = Int32(indexes[i + 1])
        } else if current >= 0 {
            player.currentVideoSubTitleIndex = -1
        } else {
            player.currentVideoSubTitleIndex = Int32(indexes[0])
        }
    }
}

struct VlcSurface: UIViewRepresentable {
    let url: String
    let box: VlcBox
    var headers: [String: String] = [:]
    var live = false

    func makeUIView(context: Context) -> UIView {
        let view = UIView()
        view.backgroundColor = .black
        let player = VLCMediaPlayer(options: SubtitleLook.vlc) ?? VLCMediaPlayer()
        player.drawable = view
        if let mediaURL = URL(string: url) {
            let prefs = UserDefaults.standard
            box.compression = prefs.bool(forKey: "eq") && prefs.bool(forKey: "compressor")
            YAiPlayerConfigureMedia(player, mediaURL, box.compression, headers["User-Agent"] ?? "", headers["Referer"] ?? "", live)
        }
        box.player = player
        player.play()
        box.applyTone()
        return view
    }

    func updateUIView(_ uiView: UIView, context: Context) {}
}
