// Copyright (C) 2026 YAi. All rights reserved.
import SwiftUI

/// Onest — шрифт YAiPlayer на всех устройствах. Размеры растут вместе с системной настройкой текста.
enum Onest {
    enum Weight: String { case regular = "Onest-Regular", medium = "Onest-Medium", semibold = "Onest-SemiBold", bold = "Onest-Bold", heavy = "Onest-ExtraBold" }

    static func size(_ value: CGFloat, _ weight: Weight = .regular, like style: Font.TextStyle = .body) -> Font {
        guard UserDefaults.standard.bool(forKey: "systemFont") else { return .custom(weight.rawValue, size: value, relativeTo: style) }
        let system: Font.Weight = weight == .regular ? .regular : weight == .medium ? .medium : weight == .semibold ? .semibold : weight == .bold ? .bold : .heavy
        return .system(style).weight(system)
    }

    static var largeTitle: Font { size(32, .semibold, like: .largeTitle) }
    static var largeTitleB: Font { size(32, .bold, like: .largeTitle) }
    static var title: Font { size(26, .semibold, like: .title) }
    static var titleB: Font { size(26, .bold, like: .title) }
    static var title2: Font { size(21, .semibold, like: .title2) }
    static var title2B: Font { size(21, .bold, like: .title2) }
    static var title3: Font { size(19, .semibold, like: .title3) }
    static var title3B: Font { size(19, .bold, like: .title3) }
    static var headline: Font { size(16, .semibold, like: .headline) }
    static var headlineB: Font { size(16, .bold, like: .headline) }
    static var body: Font { size(16, .regular, like: .body) }
    static var bodyB: Font { size(16, .bold, like: .body) }
    static var callout: Font { size(15, .medium, like: .callout) }
    static var calloutB: Font { size(15, .bold, like: .callout) }
    static var subheadline: Font { size(14, .medium, like: .subheadline) }
    static var subheadlineB: Font { size(14, .bold, like: .subheadline) }
    static var footnote: Font { size(13, .regular, like: .footnote) }
    static var footnoteB: Font { size(13, .bold, like: .footnote) }
    static var caption: Font { size(12, .medium, like: .caption) }
    static var captionB: Font { size(12, .bold, like: .caption) }
    static var caption2: Font { size(11, .medium, like: .caption2) }
    static var caption2B: Font { size(11, .bold, like: .caption2) }
}
