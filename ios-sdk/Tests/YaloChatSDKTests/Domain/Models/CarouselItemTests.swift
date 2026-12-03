// Copyright (c) Yalochat, Inc. All rights reserved.

import Foundation
import Testing
@testable import YaloChatSDK

struct CarouselItemTests {
    private func carousel(_ media: [CarouselMedia?]) -> ChatMessage {
        ChatMessage(role: .agent, type: .carousel, timestamp: Date(), carousel: media.map { media in
            CarouselItem(title: "Card", media: media)
        })
    }

    @Test func cardsTakeTheShapeOfTheFirstMediaThatSaysItsSize() {
        let message: ChatMessage = carousel([
            nil,
            CarouselMedia(kind: .image, url: "https://cdn/a.jpg"),
            CarouselMedia(kind: .image, url: "https://cdn/b.jpg", width: 800, height: 0),
            CarouselMedia(kind: .video, url: "https://cdn/c.mp4", width: 1280, height: 720),
            CarouselMedia(kind: .image, url: "https://cdn/d.jpg", width: 100, height: 100),
        ])

        #expect(message.carouselAspectRatio == 1280.0 / 720.0)
    }

    @Test(arguments: [
        [],
        [nil],
        [CarouselMedia(kind: .image, url: "https://cdn/a.jpg", width: 800)],
    ] as [[CarouselMedia?]])
    func cardsAreSquareWhenNoMediaSaysItsSize(media: [CarouselMedia?]) {
        #expect(carousel(media).carouselAspectRatio == 1)
    }

    @Test func anImageLoadsAsTheImageOfAMessage() {
        let timestamp: Date = Date(timeIntervalSince1970: 1_700_000_000)

        let message: ChatMessage = CarouselMedia(kind: .image, url: "https://cdn/a.jpg").message(at: timestamp)

        #expect(message == ChatMessage(
            role: .agent,
            type: .image,
            timestamp: timestamp,
            image: ImageAttachment(mediaURL: "https://cdn/a.jpg")
        ))
    }

    @Test func aVideoLoadsAsTheVideoOfAMessage() {
        let timestamp: Date = Date(timeIntervalSince1970: 1_700_000_000)

        let message: ChatMessage = CarouselMedia(kind: .video, url: "https://cdn/a.mp4").message(at: timestamp)

        #expect(message == ChatMessage(
            role: .agent,
            type: .video,
            timestamp: timestamp,
            video: VideoAttachment(mediaURL: "https://cdn/a.mp4")
        ))
    }
}
