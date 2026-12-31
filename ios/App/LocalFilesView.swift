// Copyright (C) 2026 YAi. All rights reserved.
import AVFoundation
import SwiftUI
import UniformTypeIdentifiers

struct LocalFilesView: View {
    @EnvironmentObject var store: AppStore
    @State private var importing = false
    @State private var files: [DeviceTrack] = []
    @State private var mode = "files"
    @State private var failed = false
    @State private var pendingDelete: DeviceTrack?
    @State private var busy = true

    private var groups: [String: [DeviceTrack]] {
        Dictionary(grouping: files) { track in
            mode == "album" ? track.album : mode == "artist" ? track.artist : ""
        }
    }

    var body: some View {
        let sections = groups
        List {
            Section(store.t("local")) {
                Button(store.t("file")) { importing = true }.accessibilityIdentifier("local-import")
                Picker(store.t("local"), selection: $mode) {
                    ForEach(["files", "album", "artist", "queue"], id: \.self) { Text(store.t($0)).tag($0) }
                }.pickerStyle(.segmented)
                if busy { ProgressView() }
                if failed { Text(store.t("fileError")).foregroundStyle(.red) }
                if !busy && (mode == "queue" ? store.queue.isEmpty : files.isEmpty) { Text(store.t("empty")) }
            }
            if mode == "queue" {
                ForEach(store.queue) { item in Button(item.name) { play(item) } }
                    .onDelete { store.queue.remove(atOffsets: $0) }
                if !store.queue.isEmpty { Button(store.t("clear")) { store.queue = [] } }
            } else {
                ForEach(sections.keys.sorted(), id: \.self) { group in
                    Section(group) {
                        ForEach(sections[group] ?? []) { track in
                            HStack {
                                Button(track.id) { play(track.movie) }.accessibilityIdentifier("local-file")
                                Spacer()
                                Button { if !store.queue.contains(track.movie) { store.queue.append(track.movie) } } label: {
                                    Image(systemName: store.queue.contains(track.movie) ? "checkmark" : "text.badge.plus")
                                }.disabled(store.queue.contains(track.movie)).accessibilityLabel(store.t("addQueue")).accessibilityIdentifier("queue-add")
                            }.buttonStyle(.borderless)
                            .swipeActions { Button(store.t("delete"), role: .destructive) { pendingDelete = track } }
                        }
                    }
                }
            }
            Section(store.t("audio")) { EqualizerPanel() }
        }
        .scrollContentBackground(.hidden).background(CanvasBackground())
        .navigationTitle(store.t("local"))
        .alert(store.t("delete"), isPresented: Binding(get: { pendingDelete != nil }, set: { if !$0 { pendingDelete = nil } }), presenting: pendingDelete) { track in
            Button(store.t("delete"), role: .destructive) {
                do {
                    try FileManager.default.removeItem(at: track.url)
                    files.removeAll { $0.id == track.id }
                    store.queue.removeAll { $0.id == track.movie.id }
                } catch { failed = true }
            }
            Button(store.t("cancel"), role: .cancel) {}
        } message: { track in Text(track.id) }
        .fileImporter(isPresented: $importing, allowedContentTypes: [.movie, .audio, .mpeg4Movie, .audiovisualContent], allowsMultipleSelection: true) { result in
            guard case .success(let urls) = result else { return }
            Task {
                busy = true
                failed = false
                do { try await Task.detached { for url in urls { try DeviceMedia.copy(url) } }.value }
                catch { failed = true }
                files = await DeviceMedia.tracks()
                busy = false
            }
        }
        .task { files = await DeviceMedia.tracks(); busy = false }
    }

    private func play(_ item: MovieItem) {
        if store.showSettings {
            store.pendingLocalPlayback = item
            store.showSettings = false
        } else {
            Task { await store.launchVideo(item, episode: false) }
        }
    }
}

struct EqualizerPanel: View {
    @EnvironmentObject var store: AppStore
    @AppStorage("low") private var bass = 0.0
    @AppStorage("mid") private var mid = 0.0
    @AppStorage("high") private var treble = 0.0
    @AppStorage("eq") private var active = false
    @AppStorage("compressor") private var compressor = false
    @AppStorage("toneProfile") private var profile = "neutralTone"
    @AppStorage("clarity") private var clarity = false

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Toggle(store.t("eq") + " · VLC", isOn: $active).accessibilityIdentifier("eq-toggle")
            if active {
                Toggle(store.t("clarity"), isOn: $clarity).accessibilityIdentifier("eq-clarity")
                Toggle(store.t("compressor"), isOn: $compressor).accessibilityIdentifier("eq-compressor")
                Picker(store.t("headphones"), selection: $profile) {
                    ForEach(["neutralTone", "inEar", "overEar", "dialogue", "toneCinema", "toneNight", "toneBass", "customTone"], id: \.self) { key in
                        Text(store.t(key)).tag(key)
                    }
                }
                .accessibilityIdentifier("eq-profile")
                .onChange(of: profile) { choice in
                    switch choice {
                    case "neutralTone": bass = 0; mid = 0; treble = 0
                    case "inEar": bass = -2; mid = 1; treble = 2
                    case "overEar": bass = 2; mid = 1; treble = -1
                    case "dialogue", "toneCinema", "toneNight", "toneBass": bass = 0; mid = 0; treble = 0
                    default: break
                    }
                }
                Text(store.t("soundBoost")).font(Onest.footnote)
                slider("low", $bass)
                slider("mid", $mid)
                slider("high", $treble)
                DisclosureGroup(store.t("graphicEQ")) {
                    ForEach(0..<10,id: \.self) { i in ToneBand(index: i) }
                    Button(store.t("toneReset")) {
                        for i in 0..<10 { UserDefaults.standard.removeObject(forKey: "toneBand" + String(i)) }
                        profile = "neutralTone"; bass = 0; mid = 0; treble = 0; clarity = false
                    }.accessibilityIdentifier("eq-reset")
                }.accessibilityIdentifier("eq-bands")
            }
        }
        .padding()
    }

    private func slider(_ key: String, _ value: Binding<Double>) -> some View {
        VStack(alignment: .leading) {
            Text(store.t(key) + "  " + String(Int(value.wrappedValue)) + " dB")
            Slider(value: value, in: -12...12, step: 1, onEditingChanged: { active in if active { profile = "customTone" } }).accessibilityLabel(store.t(key))
        }
    }
}

private struct ToneBand: View {
    let index: Int
    @AppStorage private var gain: Double

    init(index: Int) {
        self.index = index
        _gain = AppStorage(wrappedValue: 0.0, "toneBand" + String(index))
    }

    var body: some View {
        let frequency = [60,170,310,600,1000,3000,6000,12000,14000,16000][index]
        HStack {
            Text(String(frequency) + " Hz").font(Onest.caption.monospacedDigit()).frame(width: 67)
            Slider(value: $gain,in: -12...12,step: 1).accessibilityLabel(String(frequency) + " Hz")
            Text(String(Int(gain)) + " dB").font(Onest.caption.monospacedDigit()).frame(width: 44)
        }
    }
}
