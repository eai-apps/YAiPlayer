// Copyright (C) 2026 YAi. All rights reserved.
import SwiftUI

struct Palette {
    var bg: Color
    var card: Color
    var text: Color
    var secondary: Color
    var accent: Color
    var live: Color
    var border: Color
}

/// Цвета YAiPlayer: тёмно-зелёный фон, стекло и акцент на выбор — те же, что на Android.
enum Theme {
    static let names = ["mint", "blue", "violet", "green", "amber"]
    /// Акцент, выбранный сейчас. Меняет AppStore; экраны перерисовываются вместе с ним.
    static var current = "mint"
    static var dark = true

    static var accent: Color { tint(current, dark: dark) }
    static var onAccent: Color {
        guard dark else { return .white }
        switch current {
        case "blue": return c(0x00315C)
        case "violet": return c(0x312170)
        case "green": return c(0x00391C)
        case "amber": return c(0x452B00)
        default: return c(0x003730)
        }
    }

    static func tint(_ name: String, dark: Bool) -> Color {
        switch name {
        case "blue": return dark ? c(0x6FB0FF) : c(0x1565C0)
        case "violet": return dark ? c(0xCBBEFF) : c(0x5B45C9)
        case "green": return dark ? c(0x6FDB94) : c(0x1B6B3F)
        case "amber": return dark ? c(0xFFB95C) : c(0x8A5100)
        default: return dark ? c(0x52DBC8) : c(0x006B5E)
        }
    }

    static func palette(name: String, dark: Bool) -> Palette {
        dark
            ? Palette(bg: c(0x040E0B), card: c(0x161D1B), text: c(0xDEE4E1), secondary: c(0x9BA8A3), accent: tint(name, dark: true), live: c(0x52DBC8), border: c(0x3F4945))
            : Palette(bg: c(0xF5FBF8), card: c(0xFFFFFF), text: c(0x171D1B), secondary: c(0x56615C), accent: tint(name, dark: false), live: c(0x006B5E), border: c(0xBFC9C4))
    }

    static func c(_ hex: Int) -> Color {
        Color(red: Double((hex >> 16) & 0xFF) / 255, green: Double((hex >> 8) & 0xFF) / 255, blue: Double(hex & 0xFF) / 255)
    }
}

/// Заливка главных кнопок и выбранных пунктов.
var spectrum: LinearGradient {
    LinearGradient(colors: [Theme.accent, Theme.accent.opacity(0.86)], startPoint: .top, endPoint: .bottom)
}
