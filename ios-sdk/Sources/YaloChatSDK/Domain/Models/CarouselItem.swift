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

extension ChatMessage {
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
