// Copyright (c) Yalochat, Inc. All rights reserved.
package ai.yalo.chat.sdk.ui.carousel

import ai.yalo.chat.sdk.R
import ai.yalo.chat.sdk.domain.models.CarouselItem
import ai.yalo.chat.sdk.domain.models.CarouselMedia
import ai.yalo.chat.sdk.domain.models.ChatMessage
import ai.yalo.chat.sdk.domain.models.MessageButton
import ai.yalo.chat.sdk.domain.models.CarouselLimits
import ai.yalo.chat.sdk.domain.models.isDrawable
import ai.yalo.chat.sdk.domain.models.limitedTo
import ai.yalo.chat.sdk.domain.models.mediaAspectRatio
import ai.yalo.chat.sdk.ui.messages.MessageButtons
import ai.yalo.chat.sdk.ui.messages.markdown.MarkdownText
import ai.yalo.chat.sdk.ui.theme.currentChatTheme
import ai.yalo.chat.sdk.ui.videos.VideoPlayer
import ai.yalo.chat.sdk.ui.videos.VideoPoster
import ai.yalo.chat.sdk.ui.videos.VideoPreview
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal const val CHAT_CAROUSEL_TAG: String = "yalo-chat-carousel"
internal const val CHAT_CAROUSEL_CARDS_TAG: String = "yalo-chat-carousel-cards"
internal const val CHAT_CAROUSEL_CARD_TAG: String = "yalo-chat-carousel-card"
internal const val CHAT_CAROUSEL_HEADER_TAG: String = "yalo-chat-carousel-header"
internal const val CHAT_CAROUSEL_FOOTER_TAG: String = "yalo-chat-carousel-footer"
internal const val CHAT_CAROUSEL_MEDIA_TAG: String = "yalo-chat-carousel-media"
internal const val CHAT_CAROUSEL_MEDIA_LOADING_TAG: String = "yalo-chat-carousel-media-loading"
internal const val CHAT_CAROUSEL_MEDIA_MISSING_TAG: String = "yalo-chat-carousel-media-missing"

private val CARD_WIDTH = 224.dp
private val CARD_GAP = 16.dp
private val CARD_PADDING = 16.dp
private val CARD_SPACING = 8.dp
private val CARD_SHAPE = RoundedCornerShape(16.dp)
private val MEDIA_SHAPE = RoundedCornerShape(2.dp)
private val MEDIA_BACKGROUND = Color(0xFFF1F3F6)

/** A carousel card's media, downloaded and ready to draw. */
internal sealed interface CarouselMediaPreview {

    data class Image(val picture: ImageBitmap) : CarouselMediaPreview

    data class Video(val preview: VideoPreview) : CarouselMediaPreview
}

/**
 * The header and body of a carousel, drawn inside the assistant bubble above
 * its cards.
 */
@Composable
internal fun CarouselBubbleBody(message: ChatMessage, modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        message.header?.takeIf { header -> header.isNotBlank() }?.let { header ->
            Text(
                text = header,
                modifier = Modifier.testTag(CHAT_CAROUSEL_HEADER_TAG),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Bold,
            )
        }
        if (message.content.isNotBlank()) {
            MarkdownText(text = message.content.limitedTo(CarouselLimits.MAX_BODY_CHARACTERS))
        }
    }
}

/** Whether a carousel has a header or body, which go in a bubble above the cards. */
internal val ChatMessage.hasCarouselBubble: Boolean
    get() = !header.isNullOrBlank() || content.isNotBlank()

/**
 * The cards of a carousel, in a row that scrolls sideways, and its footer.
 *
 * Every card draws its media at the same shape and is as tall as the tallest
 * one, so the cards line up. The caller only hands over carousels whose every
 * card has media, see [isDrawable]. Tapping a card's button goes to
 * [onButtonClick] with the card it is on, except for a link, which opens its
 * address.
 */
@Composable
internal fun CarouselMessageBody(
    message: ChatMessage,
    loadMedia: suspend (CarouselMedia) -> CarouselMediaPreview?,
    onButtonClick: (Int, MessageButton) -> Unit,
    modifier: Modifier = Modifier,
) {
    val aspectRatio = message.carousel.mediaAspectRatio
    Column(
        modifier = modifier.testTag(CHAT_CAROUSEL_TAG),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // A plain scrolling row rather than a lazy one, so every card can be
        // measured and made as tall as the tallest.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .height(IntrinsicSize.Max)
                .testTag(CHAT_CAROUSEL_CARDS_TAG),
            horizontalArrangement = Arrangement.spacedBy(CARD_GAP),
        ) {
            message.carousel.forEachIndexed { index, item ->
                CarouselCard(
                    item = item,
                    aspectRatio = aspectRatio,
                    loadMedia = loadMedia,
                    onButtonClick = { button -> onButtonClick(index, button) },
                )
            }
        }
        message.footer?.takeIf { footer -> footer.isNotBlank() }?.let { footer ->
            Text(
                text = footer,
                modifier = Modifier.testTag(CHAT_CAROUSEL_FOOTER_TAG),
                color = currentChatTheme.timestampColor.takeOrElse { LocalContentColor.current.copy(alpha = 0.6f) },
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun CarouselCard(
    item: CarouselItem,
    aspectRatio: Float,
    loadMedia: suspend (CarouselMedia) -> CarouselMediaPreview?,
    onButtonClick: (MessageButton) -> Unit,
) {
    val theme = currentChatTheme
    val colors = MaterialTheme.colorScheme
    val cardBackground = theme.carouselCardBackground.takeOrElse { colors.surface }
    val onCardBackground = theme.onCarouselCardBackground.takeOrElse { colors.onSurface }
    val cardBorder = theme.carouselCardBorderColor.takeOrElse { colors.outlineVariant }
    Surface(
        modifier = Modifier
            .width(CARD_WIDTH)
            .fillMaxHeight()
            .testTag(CHAT_CAROUSEL_CARD_TAG),
        shape = CARD_SHAPE,
        color = cardBackground,
        contentColor = onCardBackground,
        border = BorderStroke(1.dp, cardBorder),
    ) {
        Column(
            modifier = Modifier.padding(CARD_PADDING),
            verticalArrangement = Arrangement.spacedBy(CARD_SPACING),
        ) {
            item.media?.let { media ->
                CarouselCardMedia(
                    media = media,
                    loadMedia = loadMedia,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(aspectRatio)
                        .clip(MEDIA_SHAPE)
                        .background(MEDIA_BACKGROUND),
                )
            }
            if (item.title.isNotBlank()) {
                Text(
                    text = item.title.limitedTo(CarouselLimits.MAX_TITLE_CHARACTERS),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = CarouselLimits.MAX_TITLE_LINES,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            // Pushes the buttons to the bottom, so they line up across cards.
            Spacer(modifier = Modifier.weight(1f))
            if (item.buttons.isNotEmpty()) {
                MessageButtons(
                    buttons = item.buttons.take(CarouselLimits.MAX_BUTTONS),
                    onButtonClick = onButtonClick,
                    label = { button -> button.text.limitedTo(CarouselLimits.MAX_BUTTON_CHARACTERS) },
                    singleLine = true,
                )
            }
        }
    }
}

/** The card's picture, or its video's first frame that plays it when tapped. */
@Composable
private fun CarouselCardMedia(
    media: CarouselMedia,
    loadMedia: suspend (CarouselMedia) -> CarouselMediaPreview?,
    modifier: Modifier,
) {
    val state: MediaState by produceState<MediaState>(MediaState.Loading, media) {
        value = loadMedia(media)?.let { preview -> MediaState.Shown(preview) } ?: MediaState.Missing
    }
    var isPlaying by rememberSaveable(media.url) { mutableStateOf(false) }
    when (val current = state) {
        MediaState.Loading -> Box(
            modifier = modifier.testTag(CHAT_CAROUSEL_MEDIA_LOADING_TAG),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(modifier = Modifier.size(24.dp))
        }

        is MediaState.Shown -> when (val preview = current.preview) {
            is CarouselMediaPreview.Image -> Image(
                bitmap = preview.picture,
                contentDescription = stringResource(R.string.yalo_chat_image_message_description),
                modifier = modifier.testTag(CHAT_CAROUSEL_MEDIA_TAG),
                contentScale = ContentScale.Crop,
            )

            is CarouselMediaPreview.Video -> {
                VideoPoster(
                    preview = preview.preview,
                    onPlay = { isPlaying = true },
                    modifier = modifier.testTag(CHAT_CAROUSEL_MEDIA_TAG),
                    shape = RectangleShape,
                )
                if (isPlaying) {
                    VideoPlayer(file = preview.preview.file, onClose = { isPlaying = false })
                }
            }
        }

        // The room is kept so the card still lines up with the others.
        MediaState.Missing -> Box(modifier = modifier, contentAlignment = Alignment.Center) {
            Icon(
                painter = painterResource(R.drawable.yalo_chat_ic_image),
                contentDescription = stringResource(R.string.yalo_chat_image_message_description),
                modifier = Modifier
                    .size(32.dp)
                    .testTag(CHAT_CAROUSEL_MEDIA_MISSING_TAG),
                tint = LocalContentColor.current.copy(alpha = 0.4f),
            )
        }
    }
}

private sealed interface MediaState {

    data object Loading : MediaState

    data class Shown(val preview: CarouselMediaPreview) : MediaState

    data object Missing : MediaState
}
