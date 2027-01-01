// Copyright (C) 2026 YAi. All rights reserved.
import Darwin
import SwiftUI
import UserNotifications

enum LaunchMeter {
    static let started = Date()

    static func markReady() {
        let ms = Int(Date().timeIntervalSince(started) * 1000)
        let url = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appendingPathComponent("yai-launch.txt")
        let text = "launchToFirstScreenMs=\(ms)\nmemoryMB=\(memoryMB())\n"
        try? text.write(to: url, atomically: true, encoding: .utf8)
    }

    private static func memoryMB() -> Int {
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

#if DEBUG
/// Сторож главного потока для проверок: самая долгая остановка и сколько раз перерисовалась Mate.
enum Stalls {
    static var draws = 0
    static func watch() {
        let name = CommandLine.arguments.dropFirst().joined(separator: " ")
        let file = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0].appendingPathComponent("yai-stalls.txt")
        let old = (try? String(contentsOf: file, encoding: .utf8)) ?? ""
        Thread.detachNewThread {
            var worst = 0, long = 0
            while true {
                let start = Date(), done = DispatchSemaphore(value: 0)
                DispatchQueue.main.async { done.signal() }
                while done.wait(timeout: .now() + 5) == .timedOut {
                    let ms = Int(Date().timeIntervalSince(start) * 1000)
                    try? (old + "stall \(ms) now, draws \(draws) [\(name)]\n").write(to: file, atomically: true, encoding: .utf8)
                }
                let ms = Int(Date().timeIntervalSince(start) * 1000)
                worst = max(worst, ms)
                if ms > 1000 { long += 1 }
                try? (old + "worst \(worst) over1s \(long) draws \(draws) up \(Int(Date().timeIntervalSince(LaunchMeter.started))) [\(name)]\n").write(to: file, atomically: true, encoding: .utf8)
                Thread.sleep(forTimeInterval: 0.5)
            }
        }
    }
}
#endif

@main
struct YAiApp: App {
    @UIApplicationDelegateAdaptor(Orientation.self) private var orientation
    @StateObject private var store: AppStore

    init() {
        _ = LaunchMeter.started
        #if DEBUG
        if CommandLine.arguments.contains("-yai-reset") { Self.resetStorage() }
        if CommandLine.arguments.contains("-yai-reset") { Stalls.watch() }
        #endif
        UNUserNotificationCenter.current().delegate = ReminderCenter.shared
        _store = StateObject(wrappedValue: AppStore())
    }

    var body: some Scene {
        WindowGroup {
            RootView()
                .environmentObject(store)
                .environmentObject(store.account)
                .onReceive(ReminderCenter.shared.$target) { target in
                    guard let target else { return }
                    ReminderCenter.shared.target = nil
                    store.showSettings = false
                    store.openReminder(target)
                }
                .task {
                    #if DEBUG
                    LaunchMeter.markReady()
                    if let locale = ProcessInfo.processInfo.environment["YAI_TEST_LOCALE"], ["en","de","uk","ru"].contains(locale) { store.language = locale }
                    if CommandLine.arguments.contains("-fixture-library"),
                       let video = Bundle.main.url(forResource: "sample.mkv", withExtension: "bin", subdirectory: "Fixtures"),
                       let dir = try? DeviceMedia.folder() {
                        let target = dir.appendingPathComponent("YAiPlayer Test.mkv")
                        if !FileManager.default.fileExists(atPath: target.path) {
                            try? FileManager.default.copyItem(at: video, to: target)
                        }
                    }
                    for ext in ["ts", "mkv", "legacy.ts"] where CommandLine.arguments.contains("-fixture-" + ext) {
                        guard let file = Bundle.main.url(forResource: "sample." + ext, withExtension: "bin", subdirectory: "Fixtures") else { continue }
                        let target = FileManager.default.temporaryDirectory.appendingPathComponent("sample." + ext)
                        try? FileManager.default.removeItem(at: target)
                        try? FileManager.default.copyItem(at: file, to: target)
                        if let guest = store.profiles.first { store.select(guest) }
                        store.playingMovie = MovieItem(id: "fixture-" + ext, name: "YAiPlayer · " + ext, group: "", url: target.absoluteString, poster: "", plot: "", series: false, watched: false, position: 0)
                    }
                    if CommandLine.arguments.contains("-yai-benchmark") {
                        await store.runBenchmark()
                    }
                    #endif
                }
                .environment(\.locale, Locale(identifier: store.language))
                .preferredColorScheme(store.appearance == "light" ? .light : store.appearance == "dark" ? .dark : nil)
        }
    }

    private static func resetStorage() {
        if let domain = Bundle.main.bundleIdentifier { UserDefaults.standard.removePersistentDomain(forName: domain) }
        let dir = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        for name in ["episodes.json", "yai-state.json", "yai-catalog.sqlite", "yai-catalog.sqlite-wal", "yai-catalog.sqlite-shm"] {
            try? FileManager.default.removeItem(at: dir.appendingPathComponent(name))
        }
    }
}
