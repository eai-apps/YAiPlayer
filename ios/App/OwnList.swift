// Copyright (C) 2026 YAi. All rights reserved.
import SwiftUI

/// Свой порядок плейлиста: скрыть и переставить категории и каналы. Уходит в аккаунт вместе с профилем.
struct OwnList: View {
    @EnvironmentObject var store: AppStore
    @State private var edit = PlaylistEdit()
    @State private var groups = [Part]()
    @State private var ready = false
    @State private var renaming: String?
    @State private var title = ""
    @State private var target: (profile: String, source: String)?

    fileprivate struct Part: Identifiable, Sendable { let id: String; let name: String; var channels: [ChannelItem] }

    var body: some View {
        List {
            Section {
                ForEach(groups) { part in
                    HStack {
                        eye(edit.hiddenCats.contains(part.id)) { flip(part.id) }
                        NavigationLink { OwnChannels(part: part, edit: $edit, save: save) } label: {
                            HStack { Text(store.groupName(part.name)); Spacer(); Text(String(part.channels.count)).foregroundStyle(store.palette.secondary) }
                        }
                    }.opacity(edit.hiddenCats.contains(part.id) ? 0.45 : 1)
                    .swipeActions { Button(store.t("own_rename")) { title = store.groupName(part.name); renaming = part.name }.tint(store.palette.accent) }
                    .contextMenu { Button { title = store.groupName(part.name); renaming = part.name } label: { Label(store.t("own_rename"), systemImage: "pencil") } }
                }
                .onMove { from, to in groups.move(fromOffsets: from, toOffset: to); edit.catOrder = groups.map(\.id); save() }
            } footer: { Text(store.t("own_help")) }
            if edit != PlaylistEdit() { Button(store.t("own_reset"), role: .destructive) { edit = PlaylistEdit(); save(); load() } }
        }
        .scrollContentBackground(.hidden).background(CanvasBackground())
        .navigationTitle(store.t("own_list")).navigationBarTitleDisplayMode(.inline)
        .toolbar { EditButton() }
        .alert(store.t("own_rename"), isPresented: Binding(get: { renaming != nil }, set: { if !$0 { renaming = nil } })) {
            TextField(store.t("src_name"), text: $title)
            Button(store.t("sport_done")) { if let renaming { store.renameGroup(renaming, title) }; renaming = nil }
            Button(store.t("cancel"), role: .cancel) { renaming = nil }
        }
        .overlay { if !ready { ProgressView() } else if groups.isEmpty { Text(store.t("empty")).foregroundStyle(store.palette.secondary) } }
        .task { load() }
    }

    private func eye(_ hidden: Bool, run: @escaping () -> Void) -> some View {
        Button(action: run) { Image(systemName: hidden ? "eye.slash" : "eye").foregroundStyle(store.palette.accent).frame(width: 36, height: 36) }.buttonStyle(.borderless).accessibilityLabel(store.t("own_show"))
    }

    private func flip(_ id: String) {
        if edit.hiddenCats.remove(id) == nil { edit.hiddenCats.insert(id) }
        save()
    }

    private func save() { if let target { store.editHere(edit, profile: target.profile, source: target.source) } }

    private func load() {
        guard let profile = store.currentProfile?.id, let source = store.activeSourceID else { ready = true; return }
        target = (profile, source)
        edit = store.savedEdit(profile, source)
        let all = store.channels, edit = edit
        Task {
            groups = await Task.detached(priority: .userInitiated) {
                var place = [String: Int](), out = [Part]()
                for channel in all where !channel.hidden {
                    let cat = channel.ownCat
                    if let i = place[cat] { out[i].channels.append(channel) } else { place[cat] = out.count; out.append(Part(id: cat, name: channel.group, channels: [channel])) }
                }
                return PlaylistEdit.sorted(out, edit.catOrder) { $0.id }
            }.value
            ready = true
        }
    }
}

private struct OwnChannels: View {
    @EnvironmentObject var store: AppStore
    let part: OwnList.Part
    @Binding var edit: PlaylistEdit
    let save: () -> Void
    @State private var channels = [ChannelItem]()

    var body: some View {
        List {
            ForEach(channels) { channel in
                let key = channel.rid ?? "", hidden = edit.hidden.contains(key)
                HStack(spacing: 12) {
                    Button { if edit.hidden.remove(key) == nil { edit.hidden.insert(key) }; save() } label: {
                        Image(systemName: hidden ? "eye.slash" : "eye").foregroundStyle(store.palette.accent).frame(width: 36, height: 36)
                    }.buttonStyle(.borderless).accessibilityLabel(store.t("own_show")).disabled(key.isEmpty)
                    ChannelLogo(channel: channel, width: 40, height: 30)
                    Text(channel.name).lineLimit(2)
                }.opacity(hidden ? 0.45 : 1)
            }
            .onMove { from, to in channels.move(fromOffsets: from, toOffset: to); edit.order[part.id] = channels.compactMap(\.rid); save() }
        }
        .scrollContentBackground(.hidden).background(CanvasBackground())
        .navigationTitle(store.groupName(part.name)).navigationBarTitleDisplayMode(.inline).toolbar { EditButton() }
        .onAppear { if channels.isEmpty { channels = PlaylistEdit.sorted(part.channels, edit.order[part.id] ?? []) { $0.rid ?? "" } } }
    }
}

/// Проверка сети: где обрывается — интернет, наш сервер или провайдер.
struct NetworkPage: View {
    @EnvironmentObject var store: AppStore
    @State private var rows = [(String, String)]()
    @State private var running = false

    var body: some View {
        Section(store.t("net")) {
            Button(store.t("net_run")) { Task { await run() } }.disabled(running).accessibilityIdentifier("net-run")
            if running { ProgressView() }
            ForEach(rows, id: \.0) { row in HStack { Text(row.0); Spacer(); Text(row.1).foregroundStyle(store.palette.secondary) } }
        }
    }

    private func run() async {
        running = true
        rows = []
        defer { running = false }
        await probe(store.t("net_internet"), "https://www.apple.com/library/test/success.html")
        let start = Date()
        let answered = (try? await AccountAPI.call("GET", "/v1/health")) != nil
        rows.append((store.t("net_server"), answered ? ms(start) : store.t("net_bad")))
        if let source = store.activeSource, let url = URL(string: source.url), let host = url.host {
            await probe(source.name, (url.scheme ?? "http") + "://" + host + (url.port.map { ":" + String($0) } ?? "") + "/")
        }
        let speed = Date()
        if let url = URL(string: "https://speed.cloudflare.com/__down?bytes=10000000"), let (data, _) = try? await URLSession.shared.data(for: URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 30)), data.count > 1_000_000 {
            rows.append((store.t("net_speed"), String(format: "%.0f Mbit/s", Double(data.count) * 8 / 1_000_000 / Date().timeIntervalSince(speed))))
        } else { rows.append((store.t("net_speed"), store.t("net_bad"))) }
    }

    private func ms(_ start: Date) -> String { String(Int(Date().timeIntervalSince(start) * 1000)) + " ms" }

    private func probe(_ name: String, _ address: String) async {
        guard let url = URL(string: address) else { return }
        let start = Date()
        // Любой ответ, даже отказ, значит, что адрес доступен.
        let answer = try? await URLSession.shared.data(for: URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 12))
        rows.append((name, answer == nil ? store.t("net_bad") : ms(start)))
    }
}
