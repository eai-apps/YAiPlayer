// Copyright (C) 2026 YAi. All rights reserved.
import SwiftUI

struct RemoteView: View {
    @EnvironmentObject var store: AppStore
    @StateObject private var remote = TVRemote()
    @State private var code = ""
    @State private var input = ""
    @State private var tab = "remote"
    var body: some View {
        ScrollView {
            VStack(spacing: 18) {
                Picker(store.t("remote"), selection: $tab) {
                    Text(store.t("remote_tab")).tag("remote")
                    Text(store.t("tvscreen")).tag("screen")
                    Text(store.t("tvapps")).tag("apps")
                }.pickerStyle(.segmented).accessibilityIdentifier("remote-tab")
                if tab == "screen" { TvScreenView(host: remote.host) }
                else if tab == "apps" { TvAppsView(host: remote.host) }
                else if remote.phase == .ready {
                    Text(remote.host).font(Onest.headline).privacySensitive()
                    pad
                    HStack {
                        TextField(store.t("textInput"), text: $input).padding(13).glass(15)
                        Button { remote.type(input); input = "" } label: { Image(systemName: "paperplane.fill") }
                            .accessibilityLabel(store.t("send")).disabled(input.isEmpty)
                    }
                } else if remote.phase == .enterCode {
                    SecureField(store.t("tvCode"), text: $code)
                        .textInputAutocapitalization(.characters).padding(13).glass(15)
                    Button(store.t("check")) { remote.confirm(code); code = "" }.disabled(code.count != 6)
                } else if remote.phase == .connecting {
                    ProgressView()
                } else {
                    Text(store.t("networkHint")).foregroundStyle(store.palette.secondary)
                    Button { remote.search() } label: { Label(store.t("search"), systemImage: "wifi").padding(.horizontal, 20).frame(minHeight: 44).glass(22).foregroundStyle(store.palette.text) }
                        .accessibilityIdentifier("remote-discover")
                    ForEach(remote.devices.keys.sorted(), id: \.self) { name in
                        Button(name) { remote.host = remote.devices[name] ?? ""; remote.connect() }
                    }
                    TextField(store.t("deviceAddress"), text: $remote.host)
                        .padding(13).glass(15).autocorrectionDisabled().textInputAutocapitalization(.never)
                        .accessibilityIdentifier("remote-host")
                    Button(store.t("connect")) { remote.connect() }.buttonStyle(MainButton())
                        .disabled(remote.host.isEmpty).accessibilityIdentifier("remote-connect")
                    if remote.phase == .failed {
                        Text(store.t("remoteFail")).foregroundStyle(.orange)
                        Button(store.t("repair")) { remote.connect(force: true) }
                    }
                }
                if tab == "remote" && remote.phase != .idle && remote.phase != .failed {
                    Button(store.t("disconnect")) { remote.disconnect(); code = ""; input = "" }
                }
            }.frame(maxWidth: 420).padding().frame(maxWidth: .infinity)
        }
        .background(CanvasBackground())
        .navigationTitle(store.t("remote"))
        .onDisappear { remote.stop() }
    }

    private var pad: some View {
        VStack(spacing: 22) {
            ZStack {
                Circle().fill(.white.opacity(0.05)).overlay(Circle().stroke(store.palette.text.opacity(0.14), lineWidth: 1))
                VStack(spacing: 8) {
                    key(19, "chevron.up", "up")
                    HStack(spacing: 14) {
                        key(21, "chevron.left", "left")
                        Button("OK") { remote.key(23) }.font(Onest.title2B).foregroundStyle(Theme.onAccent).frame(width: 96, height: 96)
                            .background(store.palette.accent, in: Circle()).accessibilityIdentifier("remote-23")
                        key(22, "chevron.right", "right")
                    }
                    key(20, "chevron.down", "down")
                }
            }.frame(width: 264, height: 264)
            HStack(alignment: .center, spacing: 14) {
                rocker("VOL", "plus", 24, "volUp", "minus", 25, "volDown")
                LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 12), count: 3), spacing: 12) {
                    round(4, "arrow.uturn.left", "prev")
                    round(3, "house", "home")
                    round(82, "line.3.horizontal", "menu")
                    round(164, "speaker.slash", "remote_mute")
                    round(26, "power", "power")
                    round(176, "gearshape", "settings")
                }
                rocker("CH", "chevron.up", 166, "nextChannel", "chevron.down", 167, "previousChannel")
            }
            HStack(spacing: 14) {
                round(88, "backward.end", "previousChannel")
                round(89, "backward", "remote_back")
                Button { remote.key(85) } label: { Image(systemName: "playpause.fill").font(Onest.title2).foregroundStyle(Theme.onAccent).frame(width: 64, height: 64).background(store.palette.accent, in: Circle()) }
                    .accessibilityLabel(store.t("play")).accessibilityIdentifier("remote-85")
                round(90, "forward", "remote_forward")
                round(87, "forward.end", "nextChannel")
            }
            Button { remote.open("market://launch?id=com.yai.iptv.player.tv") } label: { HStack { AppMark(size: 26); Text(store.t("remote_open_app")) } }.buttonStyle(GlassChip()).accessibilityIdentifier("remote-app")
        }
    }

    private func round(_ n: Int, _ icon: String, _ label: String) -> some View {
        Button { remote.key(n) } label: { GlassIcon(symbol: icon, size: 54) }.accessibilityLabel(store.t(label)).accessibilityIdentifier("remote-\(n)").hoverEffect()
    }

    private func rocker(_ name: String, _ up: String, _ upKey: Int, _ upLabel: String, _ down: String, _ downKey: Int, _ downLabel: String) -> some View {
        VStack(spacing: 6) {
            key(upKey, up, upLabel)
            Text(name).font(Onest.captionB).foregroundStyle(store.palette.secondary)
            key(downKey, down, downLabel)
        }.padding(.vertical, 8).frame(width: 60).glass(30)
    }

    private func key(_ n: Int, _ icon: String, _ label: String) -> some View {
        Button { remote.key(n) } label: {
            Image(systemName: icon).font(Onest.title2).frame(width: 48, height: 48).foregroundStyle(store.palette.text)
        }.accessibilityLabel(store.t(label)).accessibilityIdentifier("remote-\(n)").hoverEffect()
    }
}
