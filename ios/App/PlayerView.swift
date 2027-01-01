// Copyright (C) 2026 YAi. All rights reserved.
import AVFoundation
import AVKit
import MediaPlayer
import SwiftUI

/// Какие повороты разрешены: кнопка в плеере разворачивает экран и при включённой блокировке ориентации.
final class Orientation: NSObject, UIApplicationDelegate {
    private static var forced: UIInterfaceOrientationMask?

    func application(_ application: UIApplication, supportedInterfaceOrientationsFor window: UIWindow?) -> UIInterfaceOrientationMask {
        Self.forced ?? (UIDevice.current.userInterfaceIdiom == .pad ? .all : .allButUpsideDown)
    }

    @MainActor static func turn() {
        guard let scene = scene else { return }
        let mask: UIInterfaceOrientationMask = scene.interfaceOrientation.isLandscape ? .portrait : .landscapeRight
        forced = mask
        request(mask, scene)
    }

    /// После плеера телефон снова поворачивается как обычно.
    @MainActor static func release() {
        guard forced != nil, let scene = scene else { return }
        forced = nil
        request(.portrait, scene)
    }

    @MainActor private static var scene: UIWindowScene? {
        UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first { $0.activationState == .foregroundActive }
    }

    @MainActor private static func request(_ mask: UIInterfaceOrientationMask, _ scene: UIWindowScene) {
        for window in scene.windows {
            var controller = window.rootViewController
            while let current = controller {
                current.setNeedsUpdateOfSupportedInterfaceOrientations()
                controller = current.presentedViewController
            }
        }
        scene.requestGeometryUpdate(.iOS(interfaceOrientations: mask)) { _ in }
    }
}

struct PlayerView: View {
    @EnvironmentObject var store: AppStore
    @Environment(\.dismiss) private var dismiss
    let title: String
    let url: String
    let isLive: Bool

    @State private var player = AVPlayer()
    @State private var overlay = true
    @State private var locked = false
    @State private var aspect = "fit"
    @State private var finding = false
    @State private var speeding = false
    @State private var speed: Float = 1
    @State private var ownSubtitles: URL?
    @State private var sleeping = false
    @State private var recording = false
    @State private var recorded = Set<String>()
    @State private var note = ""
    @AppStorage("stretchSd") private var stretchSd = false
    @State private var narrow = false
    @State private var status = ""
    @State private var retries = 0
    @State private var useVlc = false
    @State private var pip: AVPictureInPictureController?
    @State private var layerView: PlayerLayerView?
    @State private var vlc = VlcBox()
    @State private var progress: Double = 0
    @State private var clock = ""

    @State private var track = ""
    @State private var programme = false
    @State private var tone = false
    @State private var manuallyPaused = false
    @State private var stallSeconds = 0
    @State private var wasRunning = false
    @State private var playbackID = UUID()
    @State private var lastPlace = 0.0
    @State private var elapsed = 0.0
    @State private var duration = 0.0
    @State private var dragging = false
    @State private var videoReady = false
    #if DEBUG
    @State private var firstFixtureTime: Double?
    @State private var heldFixtureFrame = false
    private let holdFixture = CommandLine.arguments.contains("-hold-fixture-frame")
    #endif
    @State private var started = Date()
    @State private var firstFrame: Int?
    @AppStorage("compressor") private var compressor = false
    @State private var resumed = false
    @State private var mediaKey = ""
    @State private var film: MovieItem?
    @AppStorage("reconnectCount") private var reconnectCount = 2
    @AppStorage("preferredAudio") private var preferredAudio = "auto"
    @AppStorage("preferredSubs") private var preferredSubs = "auto"
    @State private var trackPreferencesSet = false
    @AppStorage("engine") private var engine = "auto"
    @AppStorage("eq") private var equalized = false

    var body: some View {
        videoCanvas
            .background(Color.black.ignoresSafeArea())
            .sheet(isPresented: $tone, onDismiss: updateSound) { soundPanel }
            .sheet(isPresented: $programme) {
                if let channel = store.playing {
                    NavigationStack { StationSchedule(channel: store.index.byID[channel.id] ?? channel) }.environmentObject(store)
                }
            }
            .sheet(isPresented: $finding) {
                if let movie = store.playingMovie { SubtitleSheet(movie: movie) { file in attach(file) }.environmentObject(store) }
            }
            .confirmationDialog(store.t("speed"), isPresented: $speeding, titleVisibility: .visible) {
                ForEach([Float(0.5), 0.75, 1, 1.25, 1.5, 2], id: \.self) { value in
                    Button(String(format: "%g×", value) + (value == speed ? " ✓" : "")) { speed = value; if useVlc { vlc.speed(value) } else { player.rate = value } }
                }
            }
        .onAppear {
            if let movie = store.playingMovie { mediaKey = store.positionKey(movie.id); film = movie }
            store.startAutoSleep()
            start()
        }
        .confirmationDialog(store.t("look_sleep"), isPresented: $sleeping, titleVisibility: .visible) {
            Button(store.t("look_sleep_off")) { store.declineSleep() }
            if isLive { Button(store.t("look_sleep_end")) { store.sleepAtEnd() } }
            ForEach([15, 30, 45, 60, 75, 90], id: \.self) { minutes in Button(store.t("look_minutes", String(minutes))) { store.sleepAfter(minutes) } }
        }
        .task {
            while !Task.isCancelled {
                tick()
                do { try await Task.sleep(nanoseconds: 1_000_000_000) } catch { return }
            }
        }
        .onChange(of: title) { _ in publishNowPlaying() }
        .onDisappear {
            saveTime()
            if let film, lastPlace > 0 { store.saveProgress(film, position: lastPlace, duration: duration) }
            if recording { vlc.record(nil) }
            player.pause()
            vlc.stop()
            clearRemote()
        }
        .onReceive(NotificationCenter.default.publisher(for: .AVPlayerItemDidPlayToEndTime)) { event in
            if !useVlc, let current = event.object as? AVPlayerItem, current === player.currentItem,
               let item = store.playingMovie, item.url == url { store.nextInQueue(after: item.id) }
        }
        .statusBarHidden(true)
    }

    private var videoCanvas: some View {
        GeometryReader { bounds in
        ZStack {
            Color.black.ignoresSafeArea()
            Group {
                if useVlc {
                    VlcSurface(url: url, box: vlc, headers: store.streamHeaders(), live: isLive).id(playbackID).scaleEffect(aspect == "fill" ? 1.25 : 1)
                } else {
                    PlayerLayerSurface(player: player, gravity: shape == "fill" ? .resizeAspectFill : shape == "wide" ? .resize : .resizeAspect) { view in
                        layerView = view
                        if AVPictureInPictureController.isPictureInPictureSupported() {
                            pip = AVPictureInPictureController(playerLayer: view.playerLayer)
                        }
                    }
                }
            }
            .frame(width: shape == "wide" ? min(bounds.size.width, bounds.size.height * 16 / 9) : bounds.size.width,
                   height: shape == "wide" ? min(bounds.size.height, bounds.size.width * 9 / 16) : bounds.size.height)
            .frame(width: bounds.size.width, height: bounds.size.height)
            .clipped()
            .contentShape(Rectangle())
            .onChange(of: shape) { value in vlc.stretch(value == "wide") }
            .gesture(DragGesture().onEnded { value in
                guard !locked, isLive else { return }
                if value.translation.width < -40 { store.zap(1) }
                if value.translation.width > 40 { store.zap(-1) }
            })
            .onTapGesture { if !locked { overlay.toggle() } }
            if locked {
                VStack {
                    Spacer()
                    Button(store.t("unlock")) { locked = false }
                        .padding()
                        .accessibilityIdentifier("player-unlock")
                }
            }
        }
        .frame(width: bounds.size.width, height: bounds.size.height)
        .overlay(alignment: .top) { if overlay && !locked { headerBar } }
        .overlay(alignment: .bottom) { if overlay && !locked { controlBar } }
        }
    }

    private func updateSound() {
        let restart = useVlc ? (vlc.compression != (equalized && compressor)) : equalized
        if restart { saveTime(); start() } else { vlc.applyTone() }
    }

    private var streamSize: CGSize {
        if useVlc { return vlc.videoSize }
        return player.currentItem?.presentationSize ?? CGSize.zero
    }

    private var soundPanel: some View {
        ScrollView {
            EqualizerPanel()
            streamStats
        }.presentationDetents([.large])
    }

    private var streamStats: some View {
        let size = streamSize
        let dimensions = String(Int(size.width)) + " × " + String(Int(size.height))
        let identifier = useVlc && vlc.hasSelectedAudio ? "audio-track-active" : "stream-engine"
        return VStack(alignment: .leading, spacing: 10) {
            Text(store.t("videoStats")).font(Onest.headline)
            Text(engineName).accessibilityIdentifier(identifier)
            if size.width > 0 { Text(store.t("videoSize") + " · " + dimensions) }
            if let value = firstFrame { Text(store.t("firstFrame") + " · " + String(value)) }
        }.frame(maxWidth: .infinity, alignment: .leading).padding()
    }

    private var headerBar: some View {
        HStack {
            Button { dismiss() } label: {
                Image(systemName: "chevron.left").font(Onest.title3B)
            }
            .accessibilityIdentifier("player-close")
            .accessibilityLabel(store.t("cancel"))
            if let channel = store.playing { StationIcon(channel: channel) }
            VStack(alignment: .leading, spacing: 2) {
                Text(title).font(Onest.headline).lineLimit(1).accessibilityIdentifier("player-title")
                Text(engineName).accessibilityIdentifier(outputIdentifier).font(Onest.caption).foregroundStyle(.white.opacity(0.7))
            }
            Spacer()
            if UIDevice.current.userInterfaceIdiom == .phone {
                Button { Orientation.turn() } label: { Image(systemName: "rotate.right").frame(width: 44, height: 44) }
                    .accessibilityLabel(store.t("player_rotate")).accessibilityIdentifier("player-rotate")
            }
            Button { tone = true } label: { Image(systemName: "slider.horizontal.3").frame(width: 44, height: 44) }.accessibilityLabel(store.t("eq")).accessibilityIdentifier("player-eq")

        }
        .foregroundStyle(.white)
        .padding(.horizontal)
        .padding(.vertical, 10)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color.black.opacity(0.72), in: RoundedRectangle(cornerRadius: 16))
        .padding(8)
    }

    private var liveTimeline: some View {
        let event = store.playing.flatMap { store.currentProgramme($0.id) }
        return HStack(spacing: 9) {
            if let event, isLive { Text(timeLabel(max(0, Date().timeIntervalSince1970 - event.start))) }
            ProgressView(value: progress).tint(Theme.accent).accessibilityIdentifier("player-progress")
            if let event, isLive { Text(timeLabel(max(0, event.stop - event.start))) }
        }.font(Onest.caption.monospacedDigit())
    }

    private var programmeTime: String {
        guard isLive, let station = store.playing, let event = store.currentProgramme(station.id) else { return clock }
        let start = Date(timeIntervalSince1970: event.start).shown(date: .omitted, time: .shortened)
        let end = Date(timeIntervalSince1970: event.stop).shown(date: .omitted, time: .shortened)
        return start + " – " + end
    }

    private var controlBar: some View {
        VStack(alignment: .leading, spacing: 8) {
            if !status.isEmpty {
                Text(status).foregroundStyle(.white).accessibilityAddTraits(.isStaticText)
                Button(store.t("retry")) { retries = 0; start() }.accessibilityIdentifier("player-retry")
            }
            HStack(alignment: .bottom) {
                if let channel = store.playing { StationIcon(channel: channel) }
                VStack(alignment: .leading, spacing: 2) {
                    Text([title, isLive ? store.playing.map { store.groupName($0.group) } ?? "" : ""].filter { !$0.isEmpty }.joined(separator: " · ")).font(Onest.caption).foregroundStyle(VizoStyle.mint).lineLimit(1)
                    Text(isLive ? (store.playing.flatMap { store.currentProgramme($0.id)?.title } ?? title) : title).font(Onest.title3B).foregroundStyle(.white).lineLimit(1)
                    Text([programmeTime, track, sleepLabel, note].filter { !$0.isEmpty }.joined(separator: " · ")).font(Onest.caption2).foregroundStyle(.white.opacity(0.75)).lineLimit(2).accessibilityIdentifier("player-line")
                    if isLive, let next = store.playing.flatMap({ store.nextProgramme($0.id) }) {
                        Text(store.t("vizo_next") + " · " + Date(timeIntervalSince1970: next.start).shown(date: .omitted, time: .shortened) + " " + next.title)
                            .font(Onest.caption2).foregroundStyle(.white.opacity(0.65)).lineLimit(1)
                    }
                }
                .contentShape(Rectangle())
                .onTapGesture { if isLive && store.playing != nil { programme = true } }
                Spacer()
                if isLive {
                    Text(store.t("onAir")).font(Onest.captionB).padding(.horizontal, 8).padding(.vertical, 4)
                        .background(Color.red).clipShape(Capsule())
                }
            }
            if !isLive && duration > 0 {
                HStack {
                    Text(timeLabel(elapsed))
                    Slider(value: $elapsed, in: 0...max(1,duration), onEditingChanged: { editing in
                        dragging = editing
                        if !editing {
                            if useVlc { vlc.seek(elapsed) } else { player.seek(to: CMTime(seconds: elapsed, preferredTimescale: 600)) }
                        }
                    }).accessibilityLabel(title).accessibilityIdentifier("player-progress")
                    Text(timeLabel(duration))
                }.font(Onest.caption.monospacedDigit())
            } else {
                liveTimeline
            }
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 10) {
                    control((useVlc ? vlc.running : player.rate > 0) ? "pause.fill" : "play.fill", "player-play") { togglePlay() }
                    if isLive {
                    control("backward.end.fill", "player-prev") { store.zap(-1) }
                    control("forward.end.fill", "player-next") { store.zap(1) }
                    control("calendar", "player-guide") { programme = true }
                    }
                    if isLive, let channel = store.playing, channel.catchup, let event = store.currentProgramme(channel.id) {
                        control("arrow.counterclockwise", "player-startover") { store.openChannel(store.index.byID[channel.id] ?? channel, programme: event) }
                    }
                    if !isLive, let channel = store.playing {
                        control("dot.radiowaves.left.and.right", "player-golive") { store.openChannel(store.index.byID[channel.id] ?? channel) }
                    }
                    if !isLive {
                        control("gobackward.10", "player-back") { jump(-10) }
                        control("goforward.10", "player-forward") { jump(10) }
                    }
                    if let movie = store.playingMovie, store.followingEpisode(movie.id) != nil {
                        control("forward.end.fill", "player-next") { store.nextInQueue(after: movie.id) }
                    } else if let movie = store.playingMovie, let index = store.queue.firstIndex(of: movie), index + 1 < store.queue.count {
                        control("forward.end.fill", "player-nextTrack") { store.nextInQueue(after: movie.id) }
                    }
                    control("list.bullet", "player-audio") { Task { await cycleAudio() } }
                    if store.playing != nil {
                    control(store.playing.flatMap { store.index.byID[$0.id] }?.favorite == true ? "heart.fill" : "heart", "player-fav") {
                        if let channel = store.playing { store.toggleFavorite(channel) }
                    }
                    }
                    control("captions.bubble", "player-subs") { Task { await cycleSubs() } }
                    if store.playingMovie != nil { control("text.magnifyingglass", "player-findsubs") { finding = true } }
                    if !isLive { control("speedometer", "player-speed") { speeding = true } }
                    control("aspectratio", "player-aspect") { aspect = aspect == "fit" ? "fill" : aspect == "fill" ? "wide" : "fit" }
                    control("lock", "player-lock") { locked = true }
                    control(store.sleepDeadline == nil ? "moon" : "moon.fill", "player-sleep") { sleeping = true }
                    if useVlc && isLive {
                    control(recording ? "stop.circle.fill" : "record.circle", "player-record") { toggleRecord() }
                    }
                    if !useVlc && pip != nil {
                    control("pip", "player-pip") { pip?.startPictureInPicture() }
                    }
                    AirPlayButton().frame(width: 42, height: 42).accessibilityIdentifier("player-airplay")
                }
                .padding(.horizontal, 4)
            }
            .frame(height: 48)
        }
        .padding(.horizontal, 16)
        .padding(.bottom, 6)
        .padding(.top, 10)
        .foregroundStyle(.white)
        .background(LinearGradient(colors: [.clear, .black.opacity(0.62), .black.opacity(0.92)], startPoint: .top, endPoint: .bottom).padding(.top,-36))
    }

    private func label(_ id: String) -> String {
        switch id {
        case "player-guide": return "program"
        case "player-startover": return "from_start"
        case "player-golive": return "vizo_to_live"
        case "player-back": return "remote_back"
        case "player-forward": return "remote_forward"
        case "player-findsubs": return "subs_find"
        case "player-speed": return "speed"
        case "player-record": return recording ? "x_record_stop" : "x_record"
        case "player-next": return isLive ? "nextChannel" : "next"
        case "player-prev": return "previousChannel"
        default: return String(id.dropFirst(7))
        }
    }

    private func control(_ icon: String, _ id: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: icon)
                .frame(width: 42, height: 42)
                .glass(22)
                .background(Circle().fill(LinearGradient(colors: id == "player-play" ? [Theme.accent, Theme.accent.opacity(0.7)] : [.white.opacity(0.08), .white.opacity(0.03)], startPoint: .topLeading, endPoint: .bottomTrailing)))
        }
        .accessibilityIdentifier(id)
        .accessibilityLabel(store.t(label(id)))
        .hoverEffect(.highlight)
    }

    /// Как показать картинку сейчас: выбор человека важнее настройки для старых каналов 4:3.
    private var shape: String { aspect == "fit" && stretchSd && isLive && narrow ? "wide" : aspect }

    private var sleepLabel: String {
        guard let end = store.sleepDeadline else { return "" }
        return "☾ " + store.t("look_minutes", String(max(1, Int((end.timeIntervalSinceNow / 60).rounded(.up)))))
    }

    private func toggleRecord() {
        guard let folder = try? DeviceMedia.folder() else { note = store.t("x_record_failed"); return }
        func files() -> Set<String> { Set((try? FileManager.default.contentsOfDirectory(atPath: folder.path)) ?? []) }
        if recording {
            vlc.record(nil)
            recording = false
            let before = recorded
            Task {
                try? await Task.sleep(nanoseconds: 700_000_000)
                note = store.t(files().subtracting(before).isEmpty ? "x_record_failed" : "x_record_saved")
            }
        } else {
            recorded = files()
            vlc.record(folder.path)
            recording = true
            note = ""
        }
    }

    private var outputIdentifier: String {
        #if DEBUG
        if useVlc && heldFixtureFrame { return "fixture-frame-held" }
        #endif
        return videoReady ? "video-ready-" + engineName : "video-waiting"
    }

    #if DEBUG
    // Keep a decoded frame available while XCTest takes a snapshot on a busy simulator.
    // Require two clock samples during actual video playback before pausing the fixture.
    private func captureFixtureFrame() {
        guard holdFixture, useVlc, videoReady, !heldFixtureFrame,
              let movie = store.playingMovie, movie.id.hasPrefix("fixture-") else { return }
        let current = vlc.elapsed
        guard let initial = firstFixtureTime else { firstFixtureTime = current; return }
        guard current >= initial + 1, current >= 3 else { return }
        manuallyPaused = true
        vlc.pause()
        heldFixtureFrame = true
    }
    #endif

    private var engineName: String {
        useVlc ? "VLC" : "AVPlayer"
    }

    private func timeLabel(_ seconds: Double) -> String {
        let value = Int(max(0, seconds))
        if value < 3600 { return String(format: "%02d:%02d", value / 60, value % 60) }
        return String(format: "%d:%02d:%02d", value / 3600, value / 60 % 60, value % 60)
    }

    private func start() {
        status = ""
        stallSeconds = 0
        started = Date()
        firstFrame = nil
        #if DEBUG
        firstFixtureTime = nil
        heldFixtureFrame = false
        #endif
        videoReady = false
        trackPreferencesSet = false
        manuallyPaused = false
        wasRunning = false
        resumed = false
        if useVlc { vlc.stop(); playbackID = UUID() }
        guard let media = URL(string: url) else { status = store.t("noStream"); return }
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .moviePlayback)
        try? AVAudioSession.sharedInstance().setActive(true)
        if (engine == "vlc" || equalized || (engine == "auto" && needsSecondEngine(url))) && VlcEngine.available {
            useVlc = true
            player.pause()
            publishNowPlaying()
            return
        }
        useVlc = false
        vlc.stop()
        if isLive, let prepared = store.preparedPlayer(url), retries == 0, prepared.currentItem != nil {
            player = prepared
            player.play()
            publishNowPlaying()
            return
        }
        let item = AVPlayerItem(asset: AppStore.asset(media, headers: store.streamHeaders()))
        player.replaceCurrentItem(with: item)
        if !mediaKey.isEmpty {
            let time = UserDefaults.standard.double(forKey: mediaKey)
            if time > 0 { player.seek(to: CMTime(seconds: time, preferredTimescale: 600)) }
        }
        player.play()
        publishNowPlaying()
    }

    private func jump(_ seconds: Double) {
        let target = min(max(0, elapsed + seconds), max(0, duration - 1))
        elapsed = target
        if useVlc { vlc.seek(target) } else { player.seek(to: CMTime(seconds: target, preferredTimescale: 600)) }
    }

    /// Внешние субтитры умеет только второй движок: переходим на него с того же места.
    private func attach(_ file: URL) {
        if useVlc { vlc.subtitles(file); return }
        saveTime()
        player.pause()
        ownSubtitles = file
        useVlc = true
        playbackID = UUID()
        resumed = false
        stallSeconds = 0
    }

    private func togglePlay() {
        manuallyPaused = useVlc ? vlc.running : player.rate > 0
        if useVlc { vlc.toggle(); return }
        if player.rate == 0 { player.play() } else { player.pause() }
    }

    private func saveTime() {
        guard !mediaKey.isEmpty, !useVlc || resumed else { return }
        let time = useVlc ? vlc.elapsed : player.currentTime().seconds
        if time.isFinite && time > 0 {
            UserDefaults.standard.set(progress >= 0.98 ? 0 : time, forKey: mediaKey)
            lastPlace = time
        }
    }

    private func tick() {
        if let end = store.sleepDeadline, end <= Date() {
            store.cancelSleep()
            manuallyPaused = true
            if recording { toggleRecord() }
            if useVlc { vlc.pause() } else { player.pause() }
        }
        let size = streamSize
        let old = size.height > 0 && size.height <= 576 && size.width / size.height < 1.6
        if old != narrow { narrow = old }
        // Поток, который плеер Apple не открыл, сразу пробует второй движок.
        if !useVlc && engine == "auto" && !manuallyPaused && player.currentItem?.status == .failed && !wasRunning {
            player.pause()
            useVlc = true
            stallSeconds = 0
        }
        videoReady = useVlc ? vlc.videoReady : (layerView?.playerLayer.isReadyForDisplay == true && player.currentTime().seconds > 0.2)
        if videoReady && firstFrame == nil { firstFrame = Int(Date().timeIntervalSince(started) * 1000) }
        #if DEBUG
        if holdFixture { captureFixtureFrame() }
        #endif
        if useVlc && !resumed && vlc.elapsed > 0 && !mediaKey.isEmpty {
            resumed = true
            let saved = UserDefaults.standard.double(forKey: mediaKey)
            if saved > 0 { vlc.seek(saved) }
        } else if !useVlc || resumed { saveTime() }
        let playingNow = useVlc ? vlc.running : player.timeControlStatus == .playing
        if playingNow && !trackPreferencesSet {
            trackPreferencesSet = true
            Task { await applyPreferences() }
        }
        if playingNow { wasRunning = true; stallSeconds = 0 }
        if playingNow, useVlc, let file = ownSubtitles { ownSubtitles = nil; vlc.subtitles(file) }
        if !isLive && !dragging {
            let time = useVlc ? vlc.elapsed : player.currentTime().seconds
            let length = useVlc ? vlc.duration : (player.currentItem?.duration.seconds ?? 0)
            if time.isFinite && length.isFinite && length > 0 {
                duration = length
                elapsed = min(length, max(0, time))
                progress = elapsed / length
            }
        }
        if useVlc && wasRunning && vlc.ended && !isLive, let item = store.playingMovie, item.url == url {
            wasRunning = false
            manuallyPaused = true
            store.nextInQueue(after: item.id)
        }
        let stalledVideo = !isLive && wasRunning && (useVlc ? !vlc.ended : player.timeControlStatus == .waitingToPlayAtSpecifiedRate)
        if !manuallyPaused && !playingNow && status.isEmpty && (isLive || !wasRunning || stalledVideo) {
            stallSeconds += useVlc && vlc.failed ? 5 : 1
            if stallSeconds >= 15 {
                if retries < reconnectCount { retries += 1; start() }
                else if !useVlc && engine == "auto" { player.pause(); useVlc = true; stallSeconds = 0 }
                else { status = store.t("failed") }
            }
        }
        clock = Date().shown(date: .omitted,time: .shortened)
        if !isLive, !useVlc, let item = player.currentItem, item.duration.seconds.isFinite, item.duration.seconds > 0 {
            progress = min(1, max(0, player.currentTime().seconds / item.duration.seconds))
        } else if isLive {
            if let ch = store.playing, let show = store.currentProgramme(ch.id) { progress = min(1, max(0, (Date().timeIntervalSince1970 - show.start) / max(1, show.stop - show.start))) } else { progress = 0 }
        }
    }

    @MainActor private func applyPreferences() async {
        if useVlc {
            vlc.prefer(audio: preferredAudio, subtitles: preferredSubs)
            return
        }
        guard let item = player.currentItem else { return }
        SubtitleLook.apply(item)
        let preferences: [(AVMediaCharacteristic, String)] = [(.audible, preferredAudio), (.legible, preferredSubs)]
        for (kind, language) in preferences where language != "auto" {
            guard let group = try? await item.asset.loadMediaSelectionGroup(for: kind), item === player.currentItem else { continue }
            if language == "off" { item.select(nil, in: group); continue }
            if let option = group.options.first(where: { ($0.extendedLanguageTag ?? $0.locale?.identifier ?? "").hasPrefix(language) }) {
                item.select(option, in: group)
            }
        }
    }

    @MainActor private func cycleAudio() async {
        if useVlc { vlc.cycleAudio(); track = vlc.audioName ?? store.t("noTracks"); return }
        guard let item = player.currentItem, let group = try? await item.asset.loadMediaSelectionGroup(for: .audible), item === player.currentItem else { track = store.t("noTracks"); return }
        defer { track = item.currentMediaSelection.selectedMediaOption(in: group)?.displayName ?? store.t("off") }
        let current = item.currentMediaSelection.selectedMediaOption(in: group)
        let options = group.options
        guard !options.isEmpty else { return }
        guard let current, let i = options.firstIndex(of: current) else {
            if let first = options.first { item.select(first, in: group) }
            return
        }
        item.select(options[(i + 1) % options.count], in: group)
    }

    @MainActor private func cycleSubs() async {
        if useVlc { vlc.cycleSubs(); track = vlc.subtitleName ?? store.t("off"); return }
        guard let item = player.currentItem, let group = try? await item.asset.loadMediaSelectionGroup(for: .legible), item === player.currentItem else { track = store.t("noTracks"); return }
        defer { track = item.currentMediaSelection.selectedMediaOption(in: group)?.displayName ?? store.t("off") }
        let current = item.currentMediaSelection.selectedMediaOption(in: group)
        if let current, let i = group.options.firstIndex(of: current), i + 1 < group.options.count {
            item.select(group.options[i + 1], in: group)
        } else if current != nil {
            item.select(nil, in: group)
        } else if let first = group.options.first {
            item.select(first, in: group)
        }
    }

    private func clearRemote() {
        let center = MPRemoteCommandCenter.shared()
        center.playCommand.removeTarget(nil)
        center.pauseCommand.removeTarget(nil)
        MPNowPlayingInfoCenter.default().nowPlayingInfo = nil
    }

    private func publishNowPlaying() {
        clearRemote()
        MPNowPlayingInfoCenter.default().nowPlayingInfo = [
            MPMediaItemPropertyTitle: title,
            MPNowPlayingInfoPropertyIsLiveStream: isLive,
        ]
        let center = MPRemoteCommandCenter.shared()
        center.playCommand.addTarget { _ in DispatchQueue.main.async { manuallyPaused = false; useVlc ? vlc.play() : player.play() }; return .success }
        center.pauseCommand.addTarget { _ in DispatchQueue.main.async { manuallyPaused = true; useVlc ? vlc.pause() : player.pause() }; return .success }
    }
}

func needsSecondEngine(_ url: String) -> Bool {
    guard let media = URL(string: url) else { return false }
    return ["ts","m2ts","mkv","avi","mpeg","mpg","divx","flv","webm","wmv","ogg","opus","ac3","dts"].contains(media.pathExtension.lowercased()) || ["udp","rtsp","rtmp","rtp"].contains(media.scheme?.lowercased() ?? "")
}

final class PlayerLayerView: UIView {
    override class var layerClass: AnyClass { AVPlayerLayer.self }
    var playerLayer: AVPlayerLayer { layer as! AVPlayerLayer }
}

struct PlayerLayerSurface: UIViewRepresentable {
    let player: AVPlayer
    let gravity: AVLayerVideoGravity
    var onReady: (PlayerLayerView) -> Void

    func makeUIView(context: Context) -> PlayerLayerView {
        let view = PlayerLayerView()
        view.playerLayer.player = player
        view.playerLayer.videoGravity = gravity
        view.backgroundColor = .black
        DispatchQueue.main.async { onReady(view) }
        return view
    }

    func updateUIView(_ view: PlayerLayerView, context: Context) {
        if view.playerLayer.player !== player { view.playerLayer.player = player }
        if view.playerLayer.videoGravity != gravity { view.playerLayer.videoGravity = gravity }
    }

    static func dismantleUIView(_ view: PlayerLayerView, coordinator: ()) {
        view.playerLayer.player = nil
    }
}

struct AirPlayButton: UIViewRepresentable {
    func makeUIView(context: Context) -> AVRoutePickerView {
        let view = AVRoutePickerView()
        view.activeTintColor = .white
        view.tintColor = .white
        return view
    }
    func updateUIView(_ uiView: AVRoutePickerView, context: Context) {}
}
