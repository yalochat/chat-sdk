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

    @Test func aCarouselWhoseCardsAllHaveMediaIsComplete() {
        let message: ChatMessage = carousel([
            CarouselMedia(kind: .image, url: "https://cdn/a.jpg"),
            CarouselMedia(kind: .video, url: "https://cdn/b.mp4"),
        ])

        #expect(message.isCompleteCarousel)
    }

    @Test(arguments: [
        [],
        [nil],
        [CarouselMedia(kind: .image, url: "https://cdn/a.jpg"), nil],
    ] as [[CarouselMedia?]])
    func aCarouselWithNoCardsOrACardWithoutMediaIsNotComplete(media: [CarouselMedia?]) {
        #expect(!carousel(media).isCompleteCarousel)
    }

    private static let media: CarouselMedia = CarouselMedia(kind: .image, url: "https://cdn/a.jpg")

    private func cards(_ count: Int, title: String = "Card", buttons: [MessageButton] = []) -> ChatMessage {
        ChatMessage(role: .agent, type: .carousel, timestamp: Date(), carousel: (0..<count).map { index in
            CarouselItem(title: "\(title)\(index)", media: Self.media, buttons: buttons)
        })
    }

    @Test func everyCardIsShown() {
        #expect(cards(12).shownCarousel.map(\.title) == (0..<12).map { index in "Card\(index)" })
    }

    @Test func oneCardIsComplete() {
        #expect(cards(1).isCompleteCarousel)
    }

    @Test func atMostTwoButtonsPerCardAreShown() {
        let buttons: [MessageButton] = ["One", "Two", "Three"].map { text in MessageButton(text: text) }

        #expect(cards(1, buttons: buttons).shownCarousel[0].buttons.map(\.text) == ["One", "Two"])
    }

    @Test func aLongTitleIsCutToItsLimit() {
        let title: String = String(repeating: "a", count: 200)

        let shown: String = cards(1, title: title).shownCarousel[0].title

        #expect(shown.count == CarouselLimits.titleCharacters)
        #expect(shown.hasSuffix("\u{2026}"))
    }

    @Test func aTitleWithinItsLimitIsKept() {
        #expect(cards(1, title: "Cola").shownCarousel[0].title == "Cola0")
    }

    @Test func aLongBodyIsCutToItsLimit() {
        let message: ChatMessage = ChatMessage(
            role: .agent,
            type: .carousel,
            timestamp: Date(),
            content: String(repeating: "b", count: 2000)
        )

        #expect(message.shownCarouselBody.count == CarouselLimits.bodyCharacters)
        #expect(message.shownCarouselBody.hasSuffix("\u{2026}"))
    }

    @Test func aLongButtonTextIsCutToItsLimit() {
        let shown: String = CarouselLimits.truncated("Add this product to my cart", to: CarouselLimits.buttonCharacters)

        #expect(shown == "Add this product to\u{2026}")
        #expect(shown.count == CarouselLimits.buttonCharacters)
    }

    @Test func storedCardsAreNeverCut() {
        let message: ChatMessage = cards(1, title: String(repeating: "a", count: 200))

        #expect(message.carousel[0].title.count == 201)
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
