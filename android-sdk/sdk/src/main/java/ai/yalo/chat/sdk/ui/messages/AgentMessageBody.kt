// Copyright (c) Yalochat, Inc. All rights reserved.
package ai.yalo.chat.sdk.ui.messages

import ai.yalo.chat.sdk.data.repositories.voice.VoicePlayback
import ai.yalo.chat.sdk.domain.models.ChatMessage
import ai.yalo.chat.sdk.domain.models.MessageType
import ai.yalo.chat.sdk.domain.models.isDrawable
import ai.yalo.chat.sdk.ui.carousel.CarouselBubbleBody
import ai.yalo.chat.sdk.ui.images.ImageMessageBody
import ai.yalo.chat.sdk.ui.messages.markdown.MarkdownText
import ai.yalo.chat.sdk.ui.videos.VideoMessageBody
import ai.yalo.chat.sdk.ui.videos.VideoPreview
import ai.yalo.chat.sdk.ui.voice.VoiceMessageBody
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.style.TextAlign

/**
 * What the channel answered.
 *
 * The body is markdown, because that is what the assistant writes and what the
 * web SDK renders. Anything the SDK cannot draw yet falls through to the
 * placeholder rather than disappearing.
 */
@Composable
internal fun AgentMessageBody(
    message: ChatMessage,
    modifier: Modifier = Modifier,
    playback: () -> VoicePlayback? = { null },
    onVoiceMessageToggled: () -> Unit = {},
    loadImage: suspend (ChatMessage) -> ImageBitmap? = { null },
    loadVideo: suspend (ChatMessage) -> VideoPreview? = { null },
    textAlign: TextAlign = TextAlign.Unspecified,
) {
    when (message.type) {
        MessageType.Text -> MarkdownText(text = message.content, modifier = modifier, textAlign = textAlign)

        MessageType.Voice -> VoiceMessageBody(
            message = message,
            playback = playback,
            onToggle = onVoiceMessageToggled,
            modifier = modifier,
        )

        MessageType.Image -> ImageMessageBody(
            message = message,
            loadImage = loadImage,
            modifier = modifier,
        )

        MessageType.Video -> VideoMessageBody(
            message = message,
            loadVideo = loadVideo,
            modifier = modifier,
        )

        MessageType.Carousel -> if (message.carousel.isDrawable) {
            CarouselBubbleBody(message = message, modifier = modifier)
        } else {
            UnsupportedMessageBody(modifier = modifier)
        }

        else -> UnsupportedMessageBody(modifier = modifier)
    }
}
