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

    private static let message: ChatMessage = ChatMessage(
        role: .agent,
        type: .carousel,
        timestamp: Date(),
        id: 1,
        carousel: [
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
            CarouselItem(title: "Water"),
            CarouselItem(),
        ]
    )

    /// Draws the carousel and waits for both of its media to be asked for, so
    /// what is drawn last is what they answered with.
    private func rendersOnceLoaded(picture: UIImage?, preview: VideoPreview?) async -> [String] {
        let asked: Recorded<String> = Recorded()
        let controller: UIHostingController = UIHostingController(rootView: CarouselMessage(
            message: Self.message,
            loadImage: { message in
                asked.append(message.image?.mediaURL ?? "")
                return picture
            },
            loadVideo: { message in
                asked.append(message.video?.mediaURL ?? "")
                return preview
            }
        ))
        let window: UIWindow = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        window.rootViewController = controller
        window.makeKeyAndVisible()
        controller.view.layoutIfNeeded()
        _ = await eventually { asked.values.count == 2 }
        controller.view.layoutIfNeeded()
        #expect(controller.view.bounds.height > 0)
        return asked.values.sorted()
    }

    @Test func loadsTheMediaOfEveryCard() async {
        #expect(await rendersOnceLoaded(picture: Self.picture, preview: Self.preview) == [
            "https://cdn/cola.jpg",
            "https://cdn/snacks.mp4",
        ])
    }

    @Test func drawsCardsWhoseMediaCannotBeRead() async {
        #expect(await rendersOnceLoaded(picture: nil, preview: nil).count == 2)
    }

    @Test func aVideoWithNoKnownLengthIsDrawn() async {
        let unknown: VideoPreview = VideoPreview(file: Self.preview.file, poster: Self.picture, duration: 0)

        #expect(await rendersOnceLoaded(picture: Self.picture, preview: unknown).count == 2)
    }
}
