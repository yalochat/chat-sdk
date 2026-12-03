// Copyright (c) Yalochat, Inc. All rights reserved.
package ai.yalo.chat.sdk.ui.carousel

import ai.yalo.chat.sdk.R
import ai.yalo.chat.sdk.domain.models.CarouselItem
import ai.yalo.chat.sdk.domain.models.CarouselMedia
import ai.yalo.chat.sdk.domain.models.ChatMessage
import ai.yalo.chat.sdk.domain.models.MessageButton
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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

internal const val CHAT_CAROUSEL_TAG: String = "yalo-chat-carousel"
internal const val CHAT_CAROUSEL_CARDS_TAG: String = "yalo-chat-carousel-cards"
internal const val CHAT_CAROUSEL_CARD_TAG: String = "yalo-chat-carousel-card"
internal const val CHAT_CAROUSEL_HEADER_TAG: String = "yalo-chat-carousel-header"
internal const val CHAT_CAROUSEL_FOOTER_TAG: String = "yalo-chat-carousel-footer"
internal const val CHAT_CAROUSEL_MEDIA_TAG: String = "yalo-chat-carousel-media"
internal const val CHAT_CAROUSEL_MEDIA_LOADING_TAG: String = "yalo-chat-carousel-media-loading"

private val CARD_WIDTH = 240.dp

/** A carousel card's media, downloaded and ready to draw. */
internal sealed interface CarouselMediaPreview {

    data class Image(val picture: ImageBitmap) : CarouselMediaPreview

    data class Video(val preview: VideoPreview) : CarouselMediaPreview
}

/**
 * A carousel the channel sent: its header and body, a row of cards that
 * scrolls sideways, and its footer.
 *
 * Every card draws its media at the same shape, so the cards line up. Tapping
 * a card's button goes to [onButtonClick] with the card it is on, except for a
 * link, which opens its address.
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
        message.header?.takeIf { header -> header.isNotBlank() }?.let { header ->
            Text(
                text = header,
                modifier = Modifier.testTag(CHAT_CAROUSEL_HEADER_TAG),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Bold,
            )
        }
        if (message.content.isNotBlank()) {
            MarkdownText(text = message.content)
        }
        if (message.carousel.isNotEmpty()) {
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(CHAT_CAROUSEL_CARDS_TAG),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(message.carousel) { index, item ->
                    CarouselCard(
                        item = item,
                        aspectRatio = aspectRatio,
                        loadMedia = loadMedia,
                        onButtonClick = { button -> onButtonClick(index, button) },
                    )
                }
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
    Surface(
        modifier = Modifier
            .width(CARD_WIDTH)
            .testTag(CHAT_CAROUSEL_CARD_TAG),
        shape = theme.assistantMessageShape,
        color = theme.assistantMessageBackground,
        contentColor = theme.onAssistantMessageBackground,
        border = BorderStroke(1.dp, theme.assistantMessageBorderColor),
    ) {
        Column {
            item.media?.let { media ->
                CarouselCardMedia(
                    media = media,
                    loadMedia = loadMedia,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(aspectRatio),
                )
            }
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (item.title.isNotBlank()) {
                    Text(text = item.title, style = MaterialTheme.typography.bodyLarge)
                }
                if (item.buttons.isNotEmpty()) {
                    MessageButtons(buttons = item.buttons, onButtonClick = onButtonClick)
                }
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
            CircularProgressIndicator()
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
        MediaState.Missing -> Box(modifier = modifier)
    }
}

private sealed interface MediaState {

    data object Loading : MediaState

    data class Shown(val preview: CarouselMediaPreview) : MediaState

    data object Missing : MediaState
}
