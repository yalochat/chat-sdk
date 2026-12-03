// Copyright (c) Yalochat, Inc. All rights reserved.

import SwiftUI

/// The cards of a carousel message side by side, in a row that scrolls
/// sideways and stops on a card. Cards use the `ChatTheme` carousel colors and
/// a thin border, with the media on top, then the title and the buttons, which
/// look like the buttons of any other message. Every card is as wide and as
/// tall as the others, and their media share one shape so they line up. A
/// tapped button reaches `onTap` with the index of its card, except a link,
/// which opens its address. Only a carousel whose cards all have media is drawn; see
/// `ChatMessage.isCompleteCarousel`.
struct CarouselMessage: View {
    static let cardWidth: CGFloat = 224
    static let cardSpacing: CGFloat = 16
    static let cardRadius: CGFloat = 16
    static let cardPadding: CGFloat = 16

    let message: ChatMessage
    var loadImage: (ChatMessage) async -> UIImage? = { _ in nil }
    var loadVideo: (ChatMessage) async -> VideoPreview? = { _ in nil }
    var onTap: (Int, MessageButton) -> Void = { _, _ in }
    @Environment(\.chatTheme) private var theme: ChatTheme

    var body: some View {
        let aspectRatio: CGFloat = CGFloat(message.carouselAspectRatio)
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(alignment: .top, spacing: Self.cardSpacing) {
                // Cards can repeat, so one is told apart by where it sits.
                ForEach(Array(message.shownCarousel.enumerated()), id: \.offset) { index, item in
                    card(item, at: index, aspectRatio: aspectRatio)
                }
            }
            // Lets every card stretch to the tallest one.
            .fixedSize(horizontal: false, vertical: true)
            .snapsToCards()
        }
        .snapsToCardsContainer()
        .accessibilityIdentifier("yalo-chat-carousel")
    }

    private func card(_ item: CarouselItem, at index: Int, aspectRatio: CGFloat) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            if let media = item.media {
                CarouselMediaView(
                    media: media,
                    timestamp: message.timestamp,
                    aspectRatio: aspectRatio,
                    loadImage: loadImage,
                    loadVideo: loadVideo
                )
            }
            if !item.title.isEmpty {
                Text(verbatim: item.title)
                    .font(theme.font(.callout).weight(.semibold))
                    .foregroundStyle(theme.onCarouselCardBackground)
                    .lineLimit(CarouselLimits.titleLines)
                    .truncationMode(.tail)
                    .fixedSize(horizontal: false, vertical: true)
            }
            // Keeps the buttons at the bottom of a card taller than its content.
            Spacer(minLength: 0)
            if !item.buttons.isEmpty {
                MessageButtons(buttons: item.buttons, labelCharacters: CarouselLimits.buttonCharacters) { button in
                    onTap(index, button)
                }
            }
        }
        .padding(Self.cardPadding)
        .frame(width: Self.cardWidth, alignment: .leading)
        .frame(maxHeight: .infinity, alignment: .top)
        .background(theme.carouselCardBackground, in: RoundedRectangle(cornerRadius: Self.cardRadius))
        .overlay(RoundedRectangle(cornerRadius: Self.cardRadius).strokeBorder(theme.carouselCardBorderColor, lineWidth: 1))
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("yalo-chat-carousel-card")
    }
}

private extension View {
    /// Stops the row on a card edge where the system can, iOS 17 and later.
    @ViewBuilder
    func snapsToCards() -> some View {
        if #available(iOS 17.0, *) {
            scrollTargetLayout()
        } else {
            self
        }
    }

    @ViewBuilder
    func snapsToCardsContainer() -> some View {
        if #available(iOS 17.0, *) {
            scrollTargetBehavior(.viewAligned)
        } else {
            self
        }
    }
}

/// The picture or video of a carousel card, cropped to `aspectRatio`. A video
/// shows its first frame and plays full screen when tapped.
private struct CarouselMediaView: View {
    let media: CarouselMedia
    let timestamp: Date
    let aspectRatio: CGFloat
    let loadImage: (ChatMessage) async -> UIImage?
    let loadVideo: (ChatMessage) async -> VideoPreview?
    @Environment(\.chatTheme) private var theme: ChatTheme
    @State private var picture: UIImage?
    @State private var preview: VideoPreview?
    @State private var isLoading: Bool = true
    @State private var isPlaying: Bool = false

    var body: some View {
        Color(red: 0xF1 / 255, green: 0xF3 / 255, blue: 0xF6 / 255)
            .aspectRatio(aspectRatio, contentMode: .fit)
            .overlay {
                if let picture {
                    Image(uiImage: picture)
                        .resizable()
                        .scaledToFill()
                        .accessibilityLabel(Text("Image", bundle: .module))
                        .accessibilityAddTraits(.isImage)
                } else if let preview {
                    poster(preview)
                } else if isLoading {
                    ProgressView()
                } else {
                    // Nowhere to read it from, which is what a failed download leaves.
                    Image(systemName: "photo")
                        .accessibilityHidden(true)
                }
            }
            .clipShape(RoundedRectangle(cornerRadius: 2))
            .accessibilityIdentifier("yalo-chat-carousel-media")
            .fullScreenCover(isPresented: $isPlaying) {
                if let preview {
                    VideoPlayerScreen(file: preview.file)
                }
            }
            .task(id: media.url) {
                switch media.kind {
                case .image:
                    picture = await loadImage(media.message(at: timestamp))
                case .video:
                    preview = await loadVideo(media.message(at: timestamp))
                }
                isLoading = false
            }
    }

    private func poster(_ preview: VideoPreview) -> some View {
        Button {
            isPlaying = true
        } label: {
            Image(uiImage: preview.poster)
                .resizable()
                .scaledToFill()
                .overlay(
                    Image(systemName: "play.fill")
                        .font(theme.font(.title2))
                        .foregroundStyle(.white)
                        .frame(width: 52, height: 52)
                        .background(Color.black.opacity(0.5), in: Circle())
                )
                .overlay(alignment: .bottomTrailing) {
                    if preview.duration > 0 {
                        Text(verbatim: VideoMessage.length(preview.duration))
                            .font(theme.font(.caption).monospacedDigit())
                            .foregroundStyle(.white)
                            .padding(.horizontal, 6)
                            .padding(.vertical, 2)
                            .background(Color.black.opacity(0.5), in: Capsule())
                            .padding(8)
                    }
                }
        }
        .buttonStyle(.plain)
        .accessibilityLabel(Text("Play video", bundle: .module))
        .accessibilityIdentifier("yalo-chat-video-play")
    }
}

#Preview {
    CarouselMessage(
        message: ChatMessage(
            role: .agent,
            type: .carousel,
            timestamp: Date(),
            id: 1,
            carousel: [
                CarouselItem(
                    title: "Classic Cola 600ml",
                    media: CarouselMedia(kind: .image, url: "https://cdn.example.com/cola.jpg", width: 800, height: 800),
                    buttons: [MessageButton(text: "Add to cart", kind: .postback)]
                ),
                CarouselItem(
                    title: "Orange Soda 2L",
                    media: CarouselMedia(kind: .image, url: "https://cdn.example.com/orange.jpg"),
                    buttons: [MessageButton(text: "View details", kind: .link, url: "https://yalo.ai")]
                ),
            ]
        ),
        loadImage: { _ in UIImage(systemName: "photo.artframe") }
    )
}
