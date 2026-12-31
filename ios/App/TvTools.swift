// Copyright (C) 2026 YAi. All rights reserved.
import SwiftUI

/// Общая часть «Экрана приставки» и «Ускорить ТВ»: подключение по отладке.
@MainActor final class TvLink: ObservableObject {
    @Published var state = "off"
    let adb = Adb()

    func connect(_ host: String) async {
        let parts = host.split(separator: ".", omittingEmptySubsequences: false).compactMap { Int($0) }
        guard parts.count == 4, parts[0] == 10 || (parts[0] == 192 && parts[1] == 168) || (parts[0] == 172 && (16...31).contains(parts[1])) else { state = "adb_address"; return }
        state = "adb_connecting"
        do {
            try await adb.connect(host) { Task { @MainActor in self.state = "adb_confirm" } }
            state = "on"
        } catch AdbError.secure { state = "adb_secure" } catch AdbError.unreachable { state = "adb_none" } catch { state = "adb_refused" }
    }

    func stop() { state = "off"; Task { await adb.close() } }
}

private struct LinkPanel: View {
    @EnvironmentObject var store: AppStore
    @ObservedObject var link: TvLink
    @Binding var host: String
    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(store.t("adb_help")).font(Onest.subheadline).foregroundStyle(store.palette.secondary)
            TextField(store.t("deviceAddress"), text: $host).keyboardType(.numbersAndPunctuation).textInputAutocapitalization(.never).autocorrectionDisabled().padding(13).glass(15).accessibilityIdentifier("adb-host")
            if link.state == "adb_connecting" || link.state == "adb_confirm" { HStack { ProgressView(); Text(store.t(link.state)) } }
            else {
                if link.state != "off" { Text(store.t(link.state)).foregroundStyle(.orange) }
                Button(store.t("connect")) { Task { await link.connect(host.trimmingCharacters(in: .whitespaces)) } }.buttonStyle(MainButton()).disabled(host.isEmpty).accessibilityIdentifier("adb-connect")
            }
        }
    }
}

/// «Экран приставки»: свежий снимок экрана телевизора в телефоне.
struct TvScreenView: View {
    @EnvironmentObject var store: AppStore
    @StateObject private var link = TvLink()
    @State var host: String
    @State private var picture: UIImage?
    @State private var failed = false

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            if link.state == "on" {
                ZStack {
                    RoundedRectangle(cornerRadius: 18).fill(.black)
                    if let picture { Image(uiImage: picture).resizable().scaledToFit() } else { ProgressView() }
                }.aspectRatio(16 / 9, contentMode: .fit).clipShape(RoundedRectangle(cornerRadius: 18))
                Text(store.t(failed ? "adb_no_picture" : "adb_screen_note")).font(Onest.caption).foregroundStyle(store.palette.secondary)
                HStack(spacing: 10) {
                    ForEach([(21, "chevron.left"), (19, "chevron.up"), (23, "circle"), (20, "chevron.down"), (22, "chevron.right"), (4, "arrow.uturn.left")], id: \.0) { item in
                        Button { press(item.0) } label: { GlassIcon(symbol: item.1, size: 46) }.buttonStyle(.plain)
                    }
                }.frame(maxWidth: .infinity)
            } else { LinkPanel(link: link, host: $host) }
        }
        .task(id: link.state) {
            guard link.state == "on" else { return }
            while !Task.isCancelled {
                do {
                    let data = try await link.adb.run("screencap -p", service: "exec:")
                    if let image = await Task.detached(operation: { UIImage(data: data)?.preparingForDisplay() }).value { picture = image; failed = false } else { failed = true }
                    try await Task.sleep(nanoseconds: 400_000_000)
                } catch is CancellationError { return } catch { link.state = "adb_refused"; return }
            }
        }
        .onDisappear { link.stop() }
    }

    private func press(_ code: Int) { Task { _ = try? await link.adb.text("input keyevent " + String(code)) } }
}

/// «Ускорить ТВ»: выключить лишние приложения приставки и вернуть обратно. Ничего не удаляется.
struct TvAppsView: View {
    @EnvironmentObject var store: AppStore
    @StateObject private var link = TvLink()
    @State var host: String
    @State private var on = [String]()
    @State private var off = [String]()
    @State private var home = Set<String>()
    @State private var keyboard = ""
    @State private var memory = ""
    @State private var query = ""
    @State private var busy = false
    @State private var notice = ""
    @State private var asking: String?
    @AppStorage("tvAppsOff") private var ours = ""

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            if link.state == "on" {
                if !memory.isEmpty { Label(memory, systemImage: "memorychip").font(Onest.subheadline) }
                Text(store.t("tvapps_help")).font(Onest.footnote).foregroundStyle(store.palette.secondary)
                HStack {
                    Button(store.t("tvapps_trim")) { act("tvapps_trimmed") { _ = try await link.adb.text("am kill-all; pm trim-caches 999G") } }
                    if !ours.isEmpty { Button(store.t("tvapps_back")) { act("tvapps_returned") { for name in ours.split(separator: ",").map(String.init) { try await set(name, true) } } } }
                }.buttonStyle(GlassChip()).disabled(busy)
                if busy { ProgressView() }
                if !notice.isEmpty { Text(store.t(notice)).font(Onest.subheadline).foregroundStyle(store.palette.accent) }
                TextField(store.t("search"), text: $query).autocorrectionDisabled().textInputAutocapitalization(.never).padding(13).glass(15)
                if !off.isEmpty { Text(store.t("tvapps_off")).font(Onest.headline); ForEach(off.filter(shown), id: \.self) { row($0, false) } }
                Text(store.t("tvapps_on")).font(Onest.headline)
                LazyVStack(spacing: 8) { ForEach(on.filter(shown), id: \.self) { row($0, true) } }
            } else { LinkPanel(link: link, host: $host) }
        }
        .task(id: link.state) { if link.state == "on" { act("") {} } }
        .onDisappear { link.stop() }
        .confirmationDialog(store.t("tvapps_ask", asking ?? ""), isPresented: Binding(get: { asking != nil }, set: { if !$0 { asking = nil } }), titleVisibility: .visible) {
            Button(store.t("tvapps_disable"), role: .destructive) { if let name = asking { act("tvapps_done") { try await set(name, false) } } }
        }
    }

    private func shown(_ name: String) -> Bool { query.isEmpty || name.localizedCaseInsensitiveContains(query) }

    private func row(_ name: String, _ active: Bool) -> some View {
        let locked = active && TvApps.locked(name, home: home, keyboard: keyboard)
        return HStack {
            Text(name).font(Onest.subheadline).lineLimit(2)
            Spacer()
            if locked { Image(systemName: "lock").foregroundStyle(store.palette.secondary).accessibilityLabel(store.t("tvapps_locked")) }
            else { Button(store.t(active ? "tvapps_disable" : "tvapps_enable")) { if active { asking = name } else { act("tvapps_done") { try await set(name, true) } } }.buttonStyle(GlassChip()).disabled(busy) }
        }.padding(12).glass(16)
    }

    /// Приставка обязана подтвердить новое состояние: молчание — это отказ.
    private func set(_ name: String, _ active: Bool) async throws {
        guard TvApps.safe(name), active || !TvApps.locked(name, home: home, keyboard: keyboard) else { throw AdbError.broken }
        let answer = try await link.adb.text((active ? "pm enable --user 0 " : "pm disable-user --user 0 ") + name)
        guard answer.contains("new state: " + (active ? "enabled" : "disabled")) else { throw AdbError.remote(answer) }
        var list = Set(ours.split(separator: ",").map(String.init))
        if active { list.remove(name) } else { list.insert(name) }
        ours = list.sorted().joined(separator: ",")
    }

    private func act(_ done: String, _ work: @escaping () async throws -> Void) {
        guard !busy else { return }
        busy = true
        notice = ""
        Task {
            var result = done
            do { try await work() } catch { result = "tvapps_failed" }
            do {
                // Сначала узнаём, что трогать нельзя, и только потом показываем список.
                home = TvApps.home(try await link.adb.text("cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME"))
                keyboard = String(try await link.adb.text("settings get secure default_input_method").trimmingCharacters(in: .whitespacesAndNewlines).prefix { $0 != "/" })
                if home.isEmpty { result = "tvapps_unknown"; on = [] } else { on = TvApps.names(try await link.adb.text("pm list packages -e --user 0")).sorted() }
                off = TvApps.names(try await link.adb.text("pm list packages -d --user 0")).sorted()
                let info = try await link.adb.text("cat /proc/meminfo")
                func kb(_ key: String) -> Int { info.split(whereSeparator: \.isNewline).first { $0.hasPrefix(key) }.flatMap { Int($0.filter(\.isNumber)) } ?? 0 }
                if kb("MemTotal") > 0 { memory = store.t("tvapps_memory", String(kb("MemAvailable") / 1024) + " / " + String(kb("MemTotal") / 1024)) }
            } catch { link.state = "adb_refused" }
            notice = result
            busy = false
        }
    }
}
