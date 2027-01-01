// Copyright (C) 2026 YAi. All rights reserved.
import SwiftUI
import AVKit

/// Общий фон: свет акцента слева сверху и синеватый справа снизу.
struct CanvasBackground: View {
    @EnvironmentObject var store: AppStore
    @Environment(\.colorScheme) private var scheme
    var welcome = false

    var body: some View {
        let night = scheme == .dark
        GeometryReader { area in
            let reach = max(area.size.width, area.size.height)
            ZStack {
                store.palette.bg
                RadialGradient(colors: [store.palette.accent.opacity(night ? 0.20 : 0.12), .clear], center: UnitPoint(x: 0.08, y: 0), startRadius: 0, endRadius: reach * 0.62)
                RadialGradient(colors: [Color(red: 0.40, green: 0.50, blue: 0.94).opacity(night ? 0.18 : 0.10), .clear], center: .bottomTrailing, startRadius: 0, endRadius: reach * 0.60)
            }
        }.ignoresSafeArea()
    }
}

/// Стекло: еле заметная заливка, светлее сверху, тонкая кромка.
struct GlassSurface: View {
    var radius: CGFloat
    @Environment(\.colorScheme) private var scheme
    var body: some View {
        let dark = scheme == .dark
        let fill = dark ? [Color.white.opacity(0.13), Color.white.opacity(0.045)] : [Color.white.opacity(0.95), Color.white.opacity(0.65)]
        let edge = dark ? [Color.white.opacity(0.24), Color.white.opacity(0.06)] : [Color.black.opacity(0.10), Color.black.opacity(0.05)]
        let shape = RoundedRectangle(cornerRadius: radius, style: .continuous)
        return shape.fill(LinearGradient(colors: fill, startPoint: .top, endPoint: .bottom))
            .overlay(shape.strokeBorder(LinearGradient(colors: edge, startPoint: .top, endPoint: .bottom), lineWidth: 1))
    }
}

extension View {
    func glass(_ radius: CGFloat = 18) -> some View {
        background(GlassSurface(radius: radius))
    }

    /// Мягкое неоновое свечение выбранного.
    func neon(_ on: Bool, _ radius: CGFloat = 18) -> some View {
        overlay(RoundedRectangle(cornerRadius: radius, style: .continuous).stroke(on ? Theme.accent : .clear, lineWidth: 2))
            .shadow(color: on ? Theme.accent.opacity(0.45) : .clear, radius: 9)
    }
}

/// Значок приложения: белый треугольник и бирюзовая точка на фиолетовом.
struct AppMark: View {
    var size: CGFloat = 40
    var body: some View {
        ZStack {
            RoundedRectangle(cornerRadius: size * 0.24, style: .continuous).fill(Theme.c(0x5B3FD6))
            Path { p in
                p.move(to: CGPoint(x: size * 0.405, y: size * 0.355))
                p.addLine(to: CGPoint(x: size * 0.72, y: size * 0.535))
                p.addLine(to: CGPoint(x: size * 0.405, y: size * 0.715))
                p.closeSubpath()
            }.fill(.white)
            Circle().fill(Theme.c(0x22D3EE)).frame(width: size * 0.13, height: size * 0.13).position(x: size * 0.73, y: size * 0.305)
        }.frame(width: size, height: size).accessibilityHidden(true)
    }
}

struct Brand: View {
    @EnvironmentObject var store: AppStore
    var size: CGFloat = 40
    var body: some View {
        HStack(spacing: size * 0.28) {
            AppMark(size: size)
            HStack(spacing: 0) {
                Text("YAi").foregroundColor(store.palette.text)
                Text("Player").foregroundColor(store.palette.accent)
            }.font(Onest.size(size * 0.62, .bold, like: .title))
        }.accessibilityElement(children: .ignore).accessibilityLabel("YAiPlayer")
    }
}

struct LookSelector: View {
    static let blocks = [Color(red: 0.25, green: 0.44, blue: 0.86), Color(red: 0.18, green: 0.72, blue: 0.48), Color(red: 0.57, green: 0.31, blue: 0.88), Color(red: 0.18, green: 0.72, blue: 0.48)]
    @EnvironmentObject var store: AppStore
    var body: some View {
        HStack(spacing: 12) {
            choice("classic")
            choice("vizo")
            choice("mate")
        }
    }

    private func choice(_ name: String) -> some View {
        Button {
            store.pickLook(name)
        } label: {
            VStack(alignment: .leading) {
                VStack(alignment: .leading, spacing: 5) {
                    if name == "classic" {
                        ForEach(0..<3, id: \.self) { i in
                            Capsule().fill(.white.opacity(0.85)).frame(width: CGFloat(72 - i*12),height: 5)
                        }
                    }
                    ForEach(0..<(name == "classic" ? 1 : 2), id: \.self) { _ in
                        HStack(spacing: 3) {
                            ForEach(0..<4, id: \.self) { i in
                                RoundedRectangle(cornerRadius: 4)
                                    .fill(name == "classic" ? LookSelector.blocks[i] : (i == 0 ? Theme.accent : Color.white.opacity(0.16)))
                                    .frame(height: name == "classic" ? 15 : 23)
                            }
                        }
                    }
                }.padding(8).background(Color.black.opacity(0.56), in: RoundedRectangle(cornerRadius: 12))
                HStack(spacing: 5) { if store.shell == name { Circle().fill(Theme.accent).frame(width: 8,height: 8) }; Text(store.t(name == "classic" ? name : "look_" + name)).font(Onest.captionB) }
            }
            .padding(8).frame(maxWidth: 148).glass().shadow(color: store.shell == name ? Theme.accent.opacity(0.42) : .clear, radius: 10)
            .overlay(RoundedRectangle(cornerRadius: 18).stroke(store.shell == name ? Theme.accent : Color.clear, lineWidth: 2))
            .overlay(alignment: .topTrailing) {
                if name == "vizo" {
                    Text(store.t("look_best")).font(Onest.caption2B).foregroundStyle(Theme.onAccent).lineLimit(1).minimumScaleFactor(0.7)
                        .padding(.horizontal, 9).padding(.vertical, 4).background(spectrum, in: Capsule()).offset(x: 6, y: -9)
                        .accessibilityIdentifier("look-best")
                }
            }
        }.buttonStyle(.plain).accessibilityIdentifier("look-" + name)
            .accessibilityAddTraits(store.shell == name ? .isSelected : [])
    }
}

struct StationIcon: View {
    let channel: ChannelItem
    var body: some View {
        AsyncImage(url: URL(string: channel.logo)) { image in
            image.resizable().scaledToFit()
        } placeholder: {
            Text(String(channel.name.prefix(1)).uppercased()).font(Onest.subheadlineB)
        }
        .frame(width: 44, height: 44)
        .background(LinearGradient(colors: [Color(red: 0.14, green: 0.21, blue: 0.20), Color(red: 0.09, green: 0.13, blue: 0.13)], startPoint: .topLeading, endPoint: .bottomTrailing), in: RoundedRectangle(cornerRadius: 11, style: .continuous))
        .foregroundStyle(.white)
        .accessibilityHidden(true)
    }
}

struct SectionHeader: View {
    @EnvironmentObject var store: AppStore
    let name: String
    @State private var look = false
    var body: some View {
        HStack(spacing: 9) {
            if name != "home" { Text(store.t(name)).font(Onest.titleB).lineLimit(1).minimumScaleFactor(0.65) }
            Spacer()
            if name == "home" && store.activeSource != nil {
                Button { Task { await store.refreshActive() } } label: { GlassIcon(symbol: "arrow.clockwise", size: 40).rotationEffect(.degrees(store.loading ? 180 : 0)) }
                    .disabled(store.loading).accessibilityLabel(store.t("vizo_sync")).accessibilityIdentifier("home-refresh")
                Button { look = true } label: { GlassIcon(symbol: "paintpalette", size: 40) }
                    .accessibilityLabel(store.t("shell_appearance")).accessibilityIdentifier("home-theme")
            }
            NavigationLink { SourcesView() } label: { Image(systemName: "plus.square.on.square").frame(width: 40,height: 40).glass(22) }
                .accessibilityLabel(store.t("sources")).accessibilityIdentifier("add-" + name)
            NavigationLink { SearchView() } label: { Image(systemName: "magnifyingglass").frame(width: 40,height: 40).glass(22) }
                .accessibilityLabel(store.t("search")).accessibilityIdentifier("search-" + name)
            Button { store.showSettings = true } label: {
                ProfileAvatar(profile: store.currentProfile, size: 40)
            }.accessibilityLabel(store.t("settings")).accessibilityIdentifier(name == "live" ? "open-live-settings" : name + "-settings")
        }.foregroundStyle(store.palette.text)
        .sheet(isPresented: $look) { LookSheet() }
    }
}

struct ProgrammeSummary: View {
    @EnvironmentObject var store: AppStore
    let channel: ChannelItem
    var body: some View {
        TimelineView(.periodic(from: Date(timeIntervalSinceReferenceDate: 0), by: 60)) { context in
            if let p = store.currentProgramme(channel.id) {
                VStack(alignment: .leading, spacing: 5) {
                Text(p.title).font(Onest.caption).lineLimit(1).foregroundStyle(store.palette.secondary)
                ProgressView(value: min(1,max(0,(context.date.timeIntervalSince1970 - p.start) / max(1,p.stop - p.start))))
                    .tint(Theme.accent).accessibilityLabel(p.title)
                }.frame(maxWidth: .infinity, alignment: .leading)
            }
        }
    }
}

struct OnAirPreview: View {
    @EnvironmentObject var store: AppStore
    let channel: ChannelItem
    var playPreview: (() -> Void)? = nil
    var body: some View {
        Button { if let playPreview { playPreview() } else { store.openChannel(channel) } } label: {
            ZStack(alignment: .bottomLeading) {
                LinearGradient(colors: [.black, .teal.opacity(0.26), .black], startPoint: .topLeading, endPoint: .bottomTrailing)
                if store.canPreview(channel) {
                    PlayerLayerSurface(player: store.previewPlayer, gravity: .resizeAspect) { _ in }
                        .allowsHitTesting(false)
                        .task(id: channel.id) { store.startPreview(channel) }
                        .onDisappear { store.pausePreview() }
                }
                LinearGradient(colors: [.black.opacity(0.52), .clear, .black.opacity(0.82)], startPoint: .top, endPoint: .bottom)
                VStack(alignment: .leading) {
                    Text("● " + store.t("onAir").uppercased()).font(Onest.caption2B).foregroundStyle(.red)
                    Spacer()
                    HStack {
                        StationIcon(channel: channel)
                        Text(channel.name).font(Onest.calloutB)
                        Spacer()
                        Image(systemName: "arrow.up.left.and.arrow.down.right")
                    }
                }.padding(12)
            }.frame(height: 190).foregroundStyle(.white).clipShape(RoundedRectangle(cornerRadius: 18))
        }.accessibilityIdentifier("channel-preview")
    }
}

struct PosterCard: View {
    let label: String
    let art: String

    var body: some View {
        let hue = Double(label.utf8.reduce(0) { ($0 * 31 + Int($1)) % 360 }) / 360
        ZStack {
            LinearGradient(colors: [Color(hue: hue,saturation: 0.6,brightness: 0.92), Color(hue: hue,saturation: 0.75,brightness: 0.25)], startPoint: .top, endPoint: .bottom)
            Circle().fill(.white.opacity(0.26)).frame(width: 55,height: 55).offset(x: 37,y: -16)
            if let url = URL(string: art), !art.isEmpty {
                AsyncImage(url: url) { image in image.resizable().scaledToFit() } placeholder: { ProgressView() }
            } else {
                Text(String(label.prefix(2))).font(Onest.title2B).foregroundStyle(.white)
            }
        }.frame(width: 158,height: 95).clipShape(RoundedRectangle(cornerRadius: 15))
    }
}

struct HomeHero: View {
    @EnvironmentObject var store: AppStore
    let channels: [ChannelItem]
    @State private var selected = 0

    var body: some View {
        TabView(selection: $selected) {
            ForEach(channels.indices, id: \.self) { i in
                slide(channels[i]).tag(i).accessibilityHidden(i != selected)
            }
        }
        .tabViewStyle(.page(indexDisplayMode: .never))
        .frame(height: 425)
        .onChange(of: channels.count) { count in if selected >= count { selected = 0 } }
    }

    private func featuredProgramme(_ channel: ChannelItem) -> some View {
        TimelineView(.periodic(from: Date(timeIntervalSinceReferenceDate: 0), by: 60)) { _ in
            let show = store.currentProgramme(channel.id)
            VStack(alignment: .leading, spacing: 8) {
                Text(store.groupName(channel.group)).foregroundStyle(Theme.accent).font(Onest.captionB)
                Text(show?.title ?? channel.name).font(Onest.size(33, .heavy, like: .largeTitle))
                    .lineLimit(2).minimumScaleFactor(0.8)
                if let show {
                    HStack {
                        Text(channel.name).lineLimit(1)
                        Text(Date(timeIntervalSince1970: show.start),style: .time)
                        Text("–")
                        Text(Date(timeIntervalSince1970: show.stop),style: .time)
                    }.font(Onest.captionB).foregroundStyle(.white.opacity(0.78))
                    if !show.detail.isEmpty {
                        Text(show.detail).font(Onest.subheadline).lineLimit(3).foregroundStyle(.white.opacity(0.9))
                    }
                }
            }
        }
    }

    private func slide(_ channel: ChannelItem) -> some View {
        ZStack(alignment: .bottomLeading) {
            LinearGradient(colors: [store.palette.accent.opacity(0.34), store.palette.accent.opacity(0.12), store.palette.bg], startPoint: .topLeading, endPoint: .bottom)
            Path { p in
                p.move(to: CGPoint(x: 0,y: 311))
                p.addLine(to: CGPoint(x: 1400,y: -105))
                p.addLine(to: CGPoint(x: 1400,y: 425))
                p.addLine(to: CGPoint(x: 0,y: 425))
            }.fill(.black.opacity(0.19))
            Circle().fill(.white.opacity(0.22)).frame(width: 151,height: 151)
                .frame(maxWidth: .infinity,maxHeight: .infinity,alignment: .topTrailing).padding(32).padding(.top,43)
            if let url = URL(string: channel.logo), !channel.logo.isEmpty {
                AsyncImage(url: url) { image in image.resizable().scaledToFit() } placeholder: { Color.clear }
                    .frame(height: 130).frame(maxWidth: .infinity,maxHeight: .infinity,alignment: .topTrailing).padding(42).padding(.top,43)
            }
            VStack(alignment: .leading,spacing: 12) {
                featuredProgramme(channel)
                HStack(spacing: 10) {
                    Button { store.openChannel(channel) } label: {
                        Label(store.t("watchNow"),systemImage: "play.fill").font(Onest.headline).foregroundStyle(Theme.onAccent)
                            .padding(.horizontal,22).frame(height: 46).background(spectrum,in: Capsule())
                    }.accessibilityIdentifier("home-banner")
                    Button { store.toggleFavorite(channel) } label: {
                        Image(systemName: channel.favorite ? "heart.fill" : "heart").frame(width: 46,height: 46).glass(24)
                    }.accessibilityLabel(store.t("favorites")).accessibilityIdentifier("home-favorite").accessibilityAddTraits(channel.favorite ? .isSelected : [])
                    HStack(spacing: 5) {
                        ForEach(channels.indices,id: \.self) { i in
                            Capsule().fill(i == selected ? Theme.accent : Color.white.opacity(0.38))
                                .frame(width: i == selected ? 18 : 5,height: 5)
                        }
                    }.accessibilityHidden(true)
                }.buttonStyle(.plain)
            }.foregroundStyle(.white).padding(18)
        }.clipped()
    }
}

struct GlassChip: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.font(Onest.captionB).lineLimit(1).minimumScaleFactor(0.7)
            .padding(.horizontal,12).frame(minHeight: 40).glass(21)
            .opacity(configuration.isPressed ? 0.6 : 1)
    }
}

/// Аватар профиля: цвет и значок те же, что на Android.
struct ProfileAvatar: View {
    static let pairs: [(Int, Int)] = [(0x2EE6D0, 0x0B6E8F), (0x5AA9FF, 0x2446C8), (0xD38BFF, 0x6A2BD9), (0xFF9A76, 0xD63A5E), (0xFFD166, 0xE07A1F), (0x7BE88E, 0x1B8A5A)]
    static let glyphs: [String?] = [nil, "bolt.fill", "star.fill", "heart.fill", "face.smiling", "soccerball", "moon.fill", "film", "tv", "music.note"]
    let profile: Profile?
    var size: CGFloat = 40
    var color: Int? = nil
    var letter: String? = nil

    private static func paint(_ hex: Int) -> Color {
        Color(red: Double((hex >> 16) & 0xFF) / 255, green: Double((hex >> 8) & 0xFF) / 255, blue: Double(hex & 0xFF) / 255)
    }

    var body: some View {
        let code = profile?.guest == true ? 104 : (color ?? profile?.color ?? 0)
        let pair = Self.pairs.indices.contains(code % 100) ? Self.pairs[code % 100] : Self.pairs[0]
        let glyph = Self.glyphs.indices.contains(code / 100) ? Self.glyphs[code / 100] : nil
        ZStack {
            Circle().fill(LinearGradient(colors: [Self.paint(pair.0), Self.paint(pair.1)], startPoint: .topLeading, endPoint: .bottomTrailing))
            Circle().fill(RadialGradient(colors: [.white.opacity(0.5), .clear], center: UnitPoint(x: 0.32, y: 0.18), startRadius: 0, endRadius: size * 0.5))
            if let glyph { Image(systemName: glyph).font(.system(size: size * 0.44)) }
            else { Text(String((letter ?? profile?.name ?? "S").trimmingCharacters(in: .whitespaces).prefix(1)).uppercased()).font(.custom("Onest-Bold", fixedSize: size * 0.42)) }
        }
        .foregroundStyle(.white).frame(width: size, height: size)
        .overlay(Circle().stroke(.white.opacity(0.35), lineWidth: 1))
        .accessibilityHidden(true)
    }
}

/// Шесть цветов оформления.
struct ThemeSwatches: View {
    @EnvironmentObject var store: AppStore

    var body: some View {
        LazyVGrid(columns: [GridItem(.adaptive(minimum: 104), spacing: 12)], spacing: 12) {
            ForEach(Theme.names, id: \.self) { name in swatch(name) }
        }
    }

    private func swatch(_ name: String) -> some View {
        let color = Theme.palette(name: name, dark: true).accent
        let paint = LinearGradient(colors: [color.opacity(0.75), color], startPoint: .leading, endPoint: .trailing)
        let active = store.theme == name
        return Button { store.theme = name; store.persistSettings() } label: {
            VStack(spacing: 6) {
                Capsule().fill(paint).frame(height: 27)
                    .overlay { if active { Image(systemName: "checkmark").font(Onest.captionB).foregroundStyle(.white) } }
                Text(store.t("accent_" + name)).font(Onest.captionB).foregroundStyle(store.palette.text)
            }.padding(7).background(active ? Color.white.opacity(0.15) : Color.clear, in: RoundedRectangle(cornerRadius: 14))
        }.buttonStyle(.plain).accessibilityIdentifier("theme-" + name)
            .accessibilityAddTraits(active ? .isSelected : [])
    }
}

/// Свайп от левого края — назад. Свои кнопки «назад» на закрывающих экранах системный жест не получают.
@MainActor final class BackSwipe: NSObject, UIGestureRecognizerDelegate {
    static let shared = BackSwipe()
    private var stack: [(UUID, () -> Void)] = []
    private weak var window: UIWindow?

    func push(_ id: UUID, _ run: @escaping () -> Void) {
        stack.removeAll { $0.0 == id }
        stack.append((id, run))
        attach()
    }

    func pop(_ id: UUID) { stack.removeAll { $0.0 == id } }

    private func attach() {
        guard window == nil,
              let found = UIApplication.shared.connectedScenes.compactMap({ $0 as? UIWindowScene }).flatMap(\.windows).first(where: \.isKeyWindow) else { return }
        let pan = UIScreenEdgePanGestureRecognizer(target: self, action: #selector(swiped(_:)))
        pan.edges = .left
        pan.delegate = self
        found.addGestureRecognizer(pan)
        window = found
    }

    @objc private func swiped(_ pan: UIScreenEdgePanGestureRecognizer) {
        guard pan.state == .ended, pan.translation(in: pan.view).x > 60 else { return }
        stack.last?.1()
    }

    func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer, shouldRecognizeSimultaneouslyWith other: UIGestureRecognizer) -> Bool { true }
}

@MainActor private struct BackSwipeModifier: ViewModifier {
    let run: () -> Void
    @State private var id = UUID()
    func body(content: Content) -> some View {
        content.onAppear { BackSwipe.shared.push(id, run) }.onDisappear { BackSwipe.shared.pop(id) }
    }
}

extension View {
    func backSwipe(_ run: @escaping () -> Void) -> some View { modifier(BackSwipeModifier(run: run)) }
}
