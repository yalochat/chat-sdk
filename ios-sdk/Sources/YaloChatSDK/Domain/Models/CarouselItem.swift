// Copyright (c) Yalochat, Inc. All rights reserved.

import Foundation

/// One card of a carousel: its media on top, then its title and its buttons.
struct CarouselItem: Equatable, Sendable, Codable {
    var title: String = ""
    var media: CarouselMedia?
    var buttons: [MessageButton] = []
}

/// The picture or video at the top of a carousel card. `url` is an address to
/// download from. `width` and `height` are in pixels, nil when the channel did
/// not say.
struct CarouselMedia: Equatable, Sendable, Codable {
    enum Kind: String, Equatable, Sendable, Codable {
        case image
        case video
    }

    var kind: Kind
    var url: String
    var width: Int?
    var height: Int?

    /// The message the chat already knows how to load this media for.
    func message(at timestamp: Date) -> ChatMessage {
        switch kind {
        case .image:
            return ChatMessage(role: .agent, type: .image, timestamp: timestamp, image: ImageAttachment(mediaURL: url))
        case .video:
            return ChatMessage(role: .agent, type: .video, timestamp: timestamp, video: VideoAttachment(mediaURL: url))
        }
    }
}

/// How much of a carousel is drawn, the limits of WhatsApp interactive media
/// carousels, so cards keep the same height. What is stored is never cut.
enum CarouselLimits {
    static let buttonsPerCard: Int = 2
    static let titleCharacters: Int = 160
    static let titleLines: Int = 3
    static let buttonCharacters: Int = 20
    static let bodyCharacters: Int = 1024

    /// `text` cut to `limit` characters, the last one an ellipsis when cut.
    static func truncated(_ text: String, to limit: Int) -> String {
        guard text.count > limit else {
            return text
        }
        return String(text.prefix(limit - 1)) + "\u{2026}"
    }
}

extension ChatMessage {
    /// The cards drawn, each with its title cut and at most
    /// `CarouselLimits.buttonsPerCard` buttons. Every card is drawn, since the
    /// channel decides how many there are. Button texts stay whole, since
    /// tapping one says its text back.
    var shownCarousel: [CarouselItem] {
        carousel.map { item in
            CarouselItem(
                title: CarouselLimits.truncated(item.title, to: CarouselLimits.titleCharacters),
                media: item.media,
                buttons: Array(item.buttons.prefix(CarouselLimits.buttonsPerCard))
            )
        }
    }

    /// The body drawn above the cards, cut to `CarouselLimits.bodyCharacters`.
    var shownCarouselBody: String {
        CarouselLimits.truncated(content, to: CarouselLimits.bodyCharacters)
    }

    /// Whether the carousel can be drawn: it has cards and every one of them
    /// has its media. Otherwise the whole carousel is shown as a message that
    /// cannot be shown, rather than as cards that do not line up.
    var isCompleteCarousel: Bool {
        !carousel.isEmpty && carousel.allSatisfy { item in item.media != nil }
    }

    /// The width over height every card of the carousel shares, so they line
    /// up: the one of the first media that says its size, square otherwise.
    var carouselAspectRatio: Double {
        let sized: CarouselMedia? = carousel.lazy.compactMap(\.media).first { media in
            (media.width ?? 0) > 0 && (media.height ?? 0) > 0
        }
        guard let sized, let width = sized.width, let height = sized.height else {
            return 1
        }
        return Double(width) / Double(height)
    }
}
