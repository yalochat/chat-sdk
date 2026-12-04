// Copyright (c) Yalochat, Inc. All rights reserved.
package ai.yalo.chat.sdk.ui

import ai.yalo.chat.sdk.domain.models.CarouselMedia
import ai.yalo.chat.sdk.ui.carousel.CarouselMediaPreview
import ai.yalo.chat.sdk.AvatarDisplay
import ai.yalo.chat.sdk.MessageButtonsPosition
import ai.yalo.chat.sdk.ImageSource
import ai.yalo.chat.sdk.QuickReplyType
import ai.yalo.chat.sdk.R
import ai.yalo.chat.sdk.SessionMode
import ai.yalo.chat.sdk.TypingIndicatorAvatarPosition
import ai.yalo.chat.sdk.TypingIndicatorType
import ai.yalo.chat.sdk.YaloChatMessageAvatar
import ai.yalo.chat.sdk.YaloChatClient
import ai.yalo.chat.sdk.YaloChatClientConfig
import ai.yalo.chat.sdk.YaloChatTexts
import ai.yalo.chat.sdk.common.session.ChatSession
import ai.yalo.chat.sdk.common.session.ephemeralIdOf
import ai.yalo.chat.sdk.common.session.newEphemeralStamp
import ai.yalo.chat.sdk.common.session.sessionOf
import ai.yalo.chat.sdk.data.repositories.voice.VoicePlayback
import ai.yalo.chat.sdk.data.repositories.voice.VoiceRecording
import ai.yalo.chat.sdk.domain.models.ChatMessage
import ai.yalo.chat.sdk.domain.models.FeedbackRating
import ai.yalo.chat.sdk.domain.models.MessageButton
import ai.yalo.chat.sdk.ui.theme.ChatTheme
import ai.yalo.chat.sdk.ui.theme.ProvideChatTheme
import ai.yalo.chat.sdk.ui.theme.currentChatTheme
import ai.yalo.chat.sdk.ui.videos.VideoPreview
import ai.yalo.chat.sdk.ui.viewmodels.ChatViewModel
import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.viewmodel.compose.viewModel

/**
 * Renders the chat inside whatever space the caller gives it.
 *
 * The chat does not apply window insets of its own, so it can be placed in a
 * `Scaffold`, a bottom sheet or any other host. Pass the padding the host hands
 * you through [modifier], for example
 * `Modifier.padding(innerPadding).consumeWindowInsets(innerPadding).imePadding()`.
 *
 * [theme] follows the host `MaterialTheme` unless you pass one in.
 *
 * Quick replies follow `quickReplyType` in the client config: a bar above the
 * message input, or chips under the message that offered them. Postback and
 * link buttons always sit under the message that sent them and stay there. A
 * link opens its address outside the chat.
 *
 * With `welcomeMessageType` set to `VerticalQuickReplies`, the channel's first
 * message is drawn alone and centered with one quick reply per line until the
 * person sends something. The [avatar] is drawn centered above that message.
 *
 * [avatar] draws whatever you want beside the channel name, an image loaded
 * with your own library or none at all. [onBack] adds a back button to the
 * header, which is absent unless you give one.
 *
 * Voice messages need the `RECORD_AUDIO` permission, which your app declares in
 * its own manifest. The chat asks the person for it the first time they tap the
 * microphone. Set `hideVoiceButton` in the client config to leave voice
 * messages out, and the permission with them.
 *
 * Image messages need no permission: the plus beside the message input opens
 * the system photo picker, which hands the chat only what the person chose. Set
 * `hideAttachmentButton` in the client config to leave the plus out. Set
 * `imageSource` to `Screenshots` to take pictures only from the Screenshots
 * folder, and `allowedImageNames` to take only pictures with certain names. Both
 * go through the system file picker, and an alert says when a picture is
 * turned away.
 *
 * The header credits Yalo under the channel name. Set `hideWatermark` in the
 * client config to leave that line out.
 *
 * Each reply from the channel carries a thumbs up and a thumbs down. The one
 * picked stays selected, and tapping it again takes the rating back. Set
 * `hideFeedbackButtons` in the client config to leave them out.
 */
@Composable
public fun Chat(
    client: YaloChatClient,
    modifier: Modifier = Modifier,
    theme: ChatTheme = ChatTheme.default(),
    avatar: (@Composable () -> Unit)? = null,
    onBack: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val session = rememberChatSession(client.config)
    val viewModel: ChatViewModel = viewModel(
        key = session.id,
        factory = ChatViewModel.factory(context, client, session),
    )
    // The line to the channel is worth holding only while the chat is on screen.
    LifecycleStartEffect(viewModel) {
        viewModel.onScreenShown()
        onStopOrDispose { viewModel.onScreenHidden() }
    }
    val startRecording = rememberMicrophoneRequest { viewModel.onStartRecording() }
    val pickImage = rememberImagePicker(
        source = client.config.imageSource,
        firstFolder = client.config.screenshotFolders.firstOrNull(),
        checksNames = client.config.allowedImageNames.isNotEmpty(),
    ) { uri -> viewModel.onImagePicked(uri) }
    if (viewModel.uiState.isImageRejected) {
        AlertDialog(
            onDismissRequest = viewModel::onImageRejectedDismissed,
            title = {
                Text(client.config.texts.imageNotAllowed ?: stringResource(R.string.yalo_chat_image_not_allowed))
            },
            confirmButton = {
                TextButton(onClick = viewModel::onImageRejectedDismissed) {
                    Text(
                        client.config.texts.invalidImageAlertButtonText
                            ?: stringResource(R.string.yalo_chat_invalid_image_alert_button),
                    )
                }
            },
        )
    }
    // Read where the waveform is drawn rather than here, so a recording moving
    // sixteen times a second does not redraw the conversation behind it.
    val recording: () -> VoiceRecording? = remember(viewModel) { { viewModel.recording } }
    val playback: () -> VoicePlayback? = remember(viewModel) { { viewModel.playback } }
    ProvideChatTheme(theme) {
        ChatLayout(
            title = viewModel.uiState.title,
            text = viewModel.uiState.draft,
            onTextChange = viewModel::onDraftChange,
            onSend = viewModel::onSend,
            modifier = modifier,
            status = viewModel.uiState.status,
            messages = viewModel.uiState.messages,
            isWaitingForReply = viewModel.uiState.isWaitingForReply,
            quickReplyType = client.config.quickReplyType,
            quickReplies = viewModel.uiState.quickReplies,
            quickRepliesMessageId = viewModel.uiState.quickRepliesMessageId,
            isWelcome = viewModel.uiState.isWelcome,
            onQuickReply = viewModel::onQuickReply,
            onPostback = viewModel::onPostback,
            avatar = avatar,
            onBack = onBack,
            hideVoiceButton = client.config.hideVoiceButton,
            recording = recording,
            onStartRecording = startRecording,
            onCancelRecording = viewModel::onCancelRecording,
            playback = playback,
            onVoiceMessageToggled = viewModel::onVoiceMessageToggled,
            hideAttachmentButton = client.config.hideAttachmentButton,
            hideWatermark = client.config.hideWatermark,
            onPickImage = pickImage,
            loadImage = viewModel::imageOf,
            loadVideo = viewModel::videoOf,
            loadCarouselMedia = viewModel::carouselMediaOf,
            onCarouselButton = viewModel::onCarouselButton,
            hideFeedbackButtons = client.config.hideFeedbackButtons,
            onFeedback = viewModel::onFeedback,
            texts = client.config.texts,
            typingIndicatorType = client.config.typingIndicatorType,
            typingIndicatorAvatarPosition = client.config.typingIndicatorAvatarPosition,
            userAvatar = client.config.userMessageAvatar,
            assistantAvatar = client.config.assistantMessageAvatar,
            avatarDisplay = client.config.avatarDisplay,
            showTimestamps = client.config.showTimestamps,
            messageButtonsPosition = client.config.messageButtonsPosition,
        )
    }
}

/**
 * The conversation this chat is on.
 *
 * In [SessionMode.Ephemeral] the id that tells one conversation from the next
 * is held in saved state, so turning the device keeps the conversation and
 * starting the app again begins a new one. Two ephemeral chats written at
 * the same place in the code, in a loop or a list, are restored by position
 * and would come back as one, so wrap those in `key(...)`.
 */
@Composable
private fun rememberChatSession(config: YaloChatClientConfig): ChatSession {
    if (config.sessionMode != SessionMode.Ephemeral) {
        return remember(config) { sessionOf(config) }
    }
    val stamp: String = rememberSaveable(config.baseSessionId) { newEphemeralStamp() }
    return remember(config, stamp) { sessionOf(config, ephemeralIdOf(stamp)) }
}

/**
 * Opens a system picker and calls [onPicked] with whatever came back.
 *
 * The picker runs outside the app and hands over the one picture the person
 * chose, so there is no gallery permission to ask for and nothing happens when
 * they back out of it. Screenshots and name checks use the file picker instead
 * of the photo picker, because only the file picker can open in a folder and
 * reliably says which folder a picture came from and what it is called.
 */
@Composable
private fun rememberImagePicker(
    source: ImageSource,
    firstFolder: String?,
    checksNames: Boolean,
    onPicked: (Uri) -> Unit,
): () -> Unit {
    val picked by rememberUpdatedState(onPicked)
    val onResult: (Uri?) -> Unit = { uri ->
        if (uri != null) {
            picked(uri)
        }
    }
    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia(), onResult)
    val screenshotsFolder = remember(firstFolder) { firstFolder?.let(::storageFolder) }
    val screenshots = rememberLauncherForActivityResult(OpenImage(screenshotsFolder), onResult)
    val files = rememberLauncherForActivityResult(OpenImage(), onResult)
    return remember(source, checksNames, photos, screenshots, files) {
        {
            when {
                source == ImageSource.Screenshots -> screenshots.launch(arrayOf(IMAGE_MIME_TYPES))
                checksNames -> files.launch(arrayOf(IMAGE_MIME_TYPES))
                else -> photos.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                )
            }
        }
    }
}

/**
 * The file picker, opened in [initialFolder] when there is one. Android 7
 * ignores the starting folder and opens wherever it likes.
 */
private class OpenImage(private val initialFolder: Uri? = null) : ActivityResultContracts.OpenDocument() {

    @SuppressLint("InlinedApi")
    override fun createIntent(context: Context, input: Array<String>): Intent {
        val intent = super.createIntent(context, input)
        if (initialFolder != null) {
            intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI, initialFolder)
        }
        return intent
    }
}

private const val IMAGE_MIME_TYPES = "image/*"

private fun storageFolder(path: String): Uri = DocumentsContract.buildDocumentUri(
    "com.android.externalstorage.documents",
    "primary:${path.trim('/')}",
)

/**
 * Asks for the microphone if it has not been granted yet, and calls [onGranted]
 * as soon as it has been.
 *
 * The permission belongs to the app rather than to the SDK, so an app that has
 * not declared `RECORD_AUDIO` gets a refusal straight back and nothing starts,
 * which is the same thing that happens when the person says no.
 */
@Composable
private fun rememberMicrophoneRequest(onGranted: () -> Unit): () -> Unit {
    val context = LocalContext.current
    val granted by rememberUpdatedState(onGranted)
    val request = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { allowed ->
        if (allowed) {
            granted()
        }
    }
    return remember(context, request) {
        {
            val allowed = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
            if (allowed == PackageManager.PERMISSION_GRANTED) {
                granted()
            } else {
                request.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }
}

@Composable
internal fun ChatLayout(
    title: String,
    text: String,
    onTextChange: (String) -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
    status: String? = null,
    messages: List<ChatMessage> = emptyList(),
    isWaitingForReply: Boolean = false,
    quickReplyType: QuickReplyType = QuickReplyType.Modal,
    quickReplies: List<MessageButton> = emptyList(),
    quickRepliesMessageId: Long? = null,
    isWelcome: Boolean = false,
    onQuickReply: (String) -> Unit = {},
    onPostback: (ChatMessage, MessageButton) -> Unit = { _, _ -> },
    avatar: (@Composable () -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    hideVoiceButton: Boolean = false,
    recording: () -> VoiceRecording? = { null },
    onStartRecording: () -> Unit = {},
    onCancelRecording: () -> Unit = {},
    playback: () -> VoicePlayback? = { null },
    onVoiceMessageToggled: (ChatMessage) -> Unit = {},
    hideAttachmentButton: Boolean = false,
    hideWatermark: Boolean = false,
    onPickImage: () -> Unit = {},
    loadImage: suspend (ChatMessage) -> ImageBitmap? = { null },
    loadVideo: suspend (ChatMessage) -> VideoPreview? = { null },
    loadCarouselMedia: suspend (CarouselMedia) -> CarouselMediaPreview? = { null },
    onCarouselButton: (ChatMessage, Int, MessageButton) -> Unit = { _, _, _ -> },
    hideFeedbackButtons: Boolean = false,
    onFeedback: (ChatMessage, FeedbackRating) -> Unit = { _, _ -> },
    texts: YaloChatTexts = YaloChatTexts(),
    typingIndicatorType: TypingIndicatorType = TypingIndicatorType.ThreeDots,
    typingIndicatorAvatarPosition: TypingIndicatorAvatarPosition = TypingIndicatorAvatarPosition.Center,
    userAvatar: YaloChatMessageAvatar = YaloChatMessageAvatar.None,
    assistantAvatar: YaloChatMessageAvatar = YaloChatMessageAvatar.None,
    avatarDisplay: AvatarDisplay = AvatarDisplay.LastInGroup,
    showTimestamps: Boolean = false,
    messageButtonsPosition: MessageButtonsPosition = MessageButtonsPosition.BelowMessage,
) {
    val inline = quickReplyType == QuickReplyType.Inline || isWelcome
    Surface(
        modifier = modifier.fillMaxSize(),
        color = currentChatTheme.background,
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            ChatHeader(
                title = title,
                status = status,
                avatar = avatar,
                onBack = onBack,
                hideWatermark = hideWatermark,
            )
            ChatMessageList(
                messages = messages,
                isWaitingForReply = isWaitingForReply,
                quickRepliesMessageId = quickRepliesMessageId.takeIf { inline },
                isWelcome = isWelcome,
                avatar = avatar,
                onQuickReply = onQuickReply,
                onPostback = onPostback,
                playback = playback,
                onVoiceMessageToggled = onVoiceMessageToggled,
                loadImage = loadImage,
                loadVideo = loadVideo,
                loadCarouselMedia = loadCarouselMedia,
                onCarouselButton = onCarouselButton,
                onFeedback = onFeedback.takeUnless { hideFeedbackButtons },
                userAvatar = userAvatar,
                assistantAvatar = assistantAvatar,
                avatarDisplay = avatarDisplay,
                showTimestamps = showTimestamps,
                messageButtonsPosition = messageButtonsPosition,
                typingIndicatorType = typingIndicatorType,
                typingIndicatorAvatarPosition = typingIndicatorAvatarPosition,
                writingIndicatorText = texts.writingIndicator,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            )
            if (!inline) {
                ChatQuickReplies(replies = quickReplies, onReplyClick = onQuickReply)
            }
            ChatFooter(
                text = text,
                onTextChange = onTextChange,
                onSend = onSend,
                hideVoiceButton = hideVoiceButton,
                hideAttachmentButton = hideAttachmentButton,
                onPickImage = onPickImage,
                recording = recording,
                onStartRecording = onStartRecording,
                onCancelRecording = onCancelRecording,
                texts = texts,
            )
        }
    }
}
