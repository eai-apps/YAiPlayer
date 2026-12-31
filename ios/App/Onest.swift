// Copyright (C) 2026 YAi. All rights reserved.
import SwiftUI

/// Onest — шрифт YAiPlayer на всех устройствах. Размеры растут вместе с системной настройкой текста.
enum Onest {
    enum Weight: String { case regular = "Onest-Regular", medium = "Onest-Medium", semibold = "Onest-SemiBold", bold = "Onest-Bold", heavy = "Onest-ExtraBold" }

    static func size(_ value: CGFloat, _ weight: Weight = .regular, like style: Font.TextStyle = .body) -> Font {
        .custom(weight.rawValue, size: value, relativeTo: style)
    }

    static let largeTitle = size(32, .semibold, like: .largeTitle)
    static let largeTitleB = size(32, .bold, like: .largeTitle)
    static let title = size(26, .semibold, like: .title)
    static let titleB = size(26, .bold, like: .title)
    static let title2 = size(21, .semibold, like: .title2)
    static let title2B = size(21, .bold, like: .title2)
    static let title3 = size(19, .semibold, like: .title3)
    static let title3B = size(19, .bold, like: .title3)
    static let headline = size(16, .semibold, like: .headline)
    static let headlineB = size(16, .bold, like: .headline)
    static let body = size(16, .regular, like: .body)
    static let bodyB = size(16, .bold, like: .body)
    static let callout = size(15, .medium, like: .callout)
    static let calloutB = size(15, .bold, like: .callout)
    static let subheadline = size(14, .medium, like: .subheadline)
    static let subheadlineB = size(14, .bold, like: .subheadline)
    static let footnote = size(13, .regular, like: .footnote)
    static let footnoteB = size(13, .bold, like: .footnote)
    static let caption = size(12, .medium, like: .caption)
    static let captionB = size(12, .bold, like: .caption)
    static let caption2 = size(11, .medium, like: .caption2)
    static let caption2B = size(11, .bold, like: .caption2)
}
