// Copyright (c) Yalochat, Inc. All rights reserved.

import SwiftUI
import Testing
@testable import YaloChatSDK

@MainActor
struct CarouselMessageTests {
    private static let picture: UIImage = UIGraphicsImageRenderer(size: CGSize(width: 40, height: 30)).image { context in
        context.fill(CGRect(x: 0, y: 0, width: 40, height: 30))
    }

    private static let preview: VideoPreview = VideoPreview(file: URL(fileURLWithPath: "/dev/null"), poster: picture, duration: 15)

    private static func carousel(_ items: [CarouselItem]) -> ChatMessage {
        ChatMessage(role: .agent, type: .carousel, timestamp: Date(), id: 1, carousel: items)
    }

    private static let message: ChatMessage = carousel([
        CarouselItem(
            title: "Cola",
            media: CarouselMedia(kind: .image, url: "https://cdn/cola.jpg", width: 800, height: 600),
            buttons: [
                MessageButton(text: "Add to cart", kind: .postback),
                MessageButton(text: "View details", kind: .link, url: "https://shop/p/1"),
            ]
        ),
        CarouselItem(
            title: "Snacks",
            media: CarouselMedia(kind: .video, url: "https://cdn/snacks.mp4"),
            buttons: [MessageButton(text: "I want it")]
        ),
        CarouselItem(media: CarouselMedia(kind: .image, url: "https://cdn/no-title.jpg")),
    ])

    /// Draws `message` and waits for every media to be asked for and answered,
    /// so what is drawn last is what they answered with.
    private func rendersOnceLoaded(
        _ message: ChatMessage = Self.message,
        picture: UIImage?,
        preview: VideoPreview?,
        theme: ChatTheme = ChatTheme()
    ) async -> [String] {
        let asked: Recorded<String> = Recorded()
        let controller: UIHostingController = UIHostingController(rootView: CarouselMessage(
            message: message,
            loadImage: { message in
                asked.append(message.image?.mediaURL ?? "")
                return picture
            },
            loadVideo: { message in
                asked.append(message.video?.mediaURL ?? "")
                return preview
            }
        ).environment(\.chatTheme, theme))
        let window: UIWindow = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        window.rootViewController = controller
        window.makeKeyAndVisible()
        controller.view.layoutIfNeeded()
        let expected: Int = message.carousel.compactMap(\.media).count
        _ = await eventually { asked.values.count == expected }
        for _ in 0..<5 {
            await Task.yield()
            controller.view.layoutIfNeeded()
        }
        #expect(controller.view.bounds.height > 0)
        withExtendedLifetime(window) {}
        return asked.values.sorted()
    }

    @Test func loadsTheMediaOfEveryCard() async {
        #expect(await rendersOnceLoaded(picture: Self.picture, preview: Self.preview) == [
            "https://cdn/cola.jpg",
            "https://cdn/no-title.jpg",
            "https://cdn/snacks.mp4",
        ])
    }

    @Test func drawsCardsWhoseMediaCannotBeRead() async {
        #expect(await rendersOnceLoaded(picture: nil, preview: nil).count == 3)
    }

    @Test func aVideoWithNoKnownLengthIsDrawn() async {
        let unknown: VideoPreview = VideoPreview(file: Self.preview.file, poster: Self.picture, duration: 0)

        #expect(await rendersOnceLoaded(picture: Self.picture, preview: unknown).count == 3)
    }

    @Test func drawsWithTheCarouselThemeColors() async {
        let theme: ChatTheme = ChatTheme(
            carouselCardBackground: .yellow,
            onCarouselCardBackground: .purple,
            carouselCardBorderColor: .red
        )

        #expect(await rendersOnceLoaded(picture: Self.picture, preview: Self.preview, theme: theme).count == 3)
    }

    @Test func drawsSelectedRepeatedAndLinkButtons() {
        let message: ChatMessage = Self.carousel([
            CarouselItem(
                title: "Cola",
                media: CarouselMedia(kind: .image, url: "https://cdn/a.jpg"),
                buttons: [
                    MessageButton(text: "Add to cart", kind: .postback, selected: true),
                    MessageButton(text: "View details", kind: .link, url: "https://shop/p/1"),
                ]
            ),
            CarouselItem(
                title: "Soda",
                media: CarouselMedia(kind: .image, url: "https://cdn/b.jpg"),
                buttons: [
                    MessageButton(text: "Add to cart", kind: .postback),
                    MessageButton(text: "I want it", kind: .reply, selected: true),
                ]
            ),
        ])

        #expect(renders(CarouselMessage(message: message)))
    }

    @Test func drawsTitlesAndLabelsLongerThanTheirLimits() {
        let message: ChatMessage = Self.carousel([
            CarouselItem(
                title: String(repeating: "Long title ", count: 30),
                media: CarouselMedia(kind: .image, url: "https://cdn/a.jpg"),
                buttons: [
                    MessageButton(text: String(repeating: "label ", count: 10), kind: .postback),
                    MessageButton(text: "one", kind: .postback),
                    MessageButton(text: "two", kind: .postback),
                ]
            ),
            CarouselItem(title: "Short", media: CarouselMedia(kind: .image, url: "https://cdn/b.jpg")),
        ])

        #expect(renders(CarouselMessage(message: message)))
    }
}
