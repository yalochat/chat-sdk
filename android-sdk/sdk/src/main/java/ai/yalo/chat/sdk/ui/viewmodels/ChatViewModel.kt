// Copyright (c) Yalochat, Inc. All rights reserved.
package ai.yalo.chat.sdk.ui.viewmodels

import ai.yalo.chat.sdk.ClearRequest
import ai.yalo.chat.sdk.ImageSource
import ai.yalo.chat.sdk.CommandHandler
import ai.yalo.chat.sdk.LogLevel
import ai.yalo.chat.sdk.SessionMode
import ai.yalo.chat.sdk.WelcomeMessageType
import ai.yalo.chat.sdk.YaloChatClient
import ai.yalo.chat.sdk.config.ChatDependencies
import ai.yalo.chat.sdk.common.images.decodeImage
import ai.yalo.chat.sdk.common.videos.decodeVideo
import ai.yalo.chat.sdk.common.session.ChatSession
import ai.yalo.chat.sdk.data.datasources.media.MediaContent
import ai.yalo.chat.sdk.data.repositories.chatmessage.ChatMessageRepository
import ai.yalo.chat.sdk.data.repositories.image.ImageRepository
import ai.yalo.chat.sdk.data.repositories.media.MediaRepository
import ai.yalo.chat.sdk.data.repositories.token.TokenRepository
import ai.yalo.chat.sdk.data.repositories.voice.VoicePlayback
import ai.yalo.chat.sdk.data.repositories.voice.VoiceRecording
import ai.yalo.chat.sdk.data.repositories.voice.VoiceRepository
import ai.yalo.chat.sdk.data.repositories.yalomessage.YaloMessageRepository
import ai.yalo.chat.sdk.domain.models.CarouselMedia
import ai.yalo.chat.sdk.domain.models.CarouselMediaType
import ai.yalo.chat.sdk.domain.models.ChatMessage
import ai.yalo.chat.sdk.domain.models.CommandRequest
import ai.yalo.chat.sdk.domain.models.FeedbackRating
import ai.yalo.chat.sdk.domain.models.ImageAttachment
import ai.yalo.chat.sdk.domain.models.MessageButton
import ai.yalo.chat.sdk.domain.models.MessageRole
import ai.yalo.chat.sdk.domain.models.MessageType
import ai.yalo.chat.sdk.domain.models.VideoAttachment
import ai.yalo.chat.sdk.domain.models.quickReplies
import ai.yalo.chat.sdk.log.YaloLog
import ai.yalo.chat.sdk.ui.carousel.CarouselMediaPreview
import ai.yalo.chat.sdk.ui.videos.VideoPreview
import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.regex.PatternSyntaxException
import kotlin.time.Duration.Companion.seconds

/**
 * Everything the chat screen shows at a given moment.
 *
 * [status] is the line under the channel name, for things like "typing...".
 * Nothing produces it yet, so the header leaves it out until the message
 * repository starts reporting it.
 *
 * [quickReplies] are the answers the conversation is offering now, and
 * [quickRepliesMessageId] is the message that offered them. Both are here
 * whatever the chat does with them, because where they are drawn is a matter of
 * configuration and which ones are live is not.
 *
 * [isWelcome] is true while the conversation is only the channel's first
 * message and the client config asks for it to be drawn as a welcome.
 *
 * [isImageRejected] is true while the alert saying a picked picture was turned
 * away is up.
 */
internal data class ChatUiState(
    val title: String,
    val draft: String = "",
    val status: String? = null,
    val messages: List<ChatMessage> = emptyList(),
    val isWaitingForReply: Boolean = false,
    val quickReplies: List<MessageButton> = emptyList(),
    val quickRepliesMessageId: Long? = null,
    val isWelcome: Boolean = false,
    val isImageRejected: Boolean = false,
)

/**
 * Holds the chat screen state and turns what the user does into stored
 * messages.
 *
 * Sending writes through [chatMessageRepository] and then reads the
 * conversation back, so what the screen shows is what storage actually holds
 * rather than a separate copy that can drift from it. Only once the message is
 * stored does it go to the channel through [yaloMessageRepository], so a
 * message the app has shown is one it can send again rather than one it has
 * lost.
 *
 * The draft goes through [SavedStateHandle], so a half typed message survives
 * both a rotation and the process being killed in the background.
 *
 * [recording] and [playback] are kept apart from [uiState] because they change
 * many times a second while a voice note is being made or listened to. Only the
 * part of the screen that draws a waveform reads them, so the conversation is
 * not redrawn on every reading of how loud the room is.
 */
internal class ChatViewModel(
    title: String,
    private val chatMessageRepository: ChatMessageRepository,
    private val yaloMessageRepository: YaloMessageRepository,
    private val savedState: SavedStateHandle,
    private val mediaRepository: MediaRepository,
    private val voiceRepository: VoiceRepository,
    private val imageRepository: ImageRepository,
    private val tokenRepository: TokenRepository,
    private val sessionId: String,
    private val ephemeral: Boolean,
    /** Where a session keeps what it put on disk, for any session id. */
    private val sessionFiles: (String) -> File,
    /**
     * Where tidying up runs. It has to outlive this view model, because
     * tidying up starts as the view model is being cleared and
     * `viewModelScope` is already cancelled by then.
     */
    private val sessionScope: CoroutineScope,
    hostMessages: Flow<String> = emptyFlow(),
    /** Emits every time the host empties the storage. */
    clearRequests: Flow<ClearRequest> = emptyFlow(),
    private val openContext: Map<String, String> = emptyMap(),
    private val welcomeMessageType: WelcomeMessageType = WelcomeMessageType.None,
    private val imageSource: ImageSource = ImageSource.All,
    private val screenshotFolders: List<String> = listOf("Pictures/Screenshots", "DCIM/Screenshots"),
    private val allowedImageNames: List<String> = emptyList(),
    /** The handler the host registered for a command, or null when it registered none. */
    private val commandHandlers: (String) -> CommandHandler? = { null },
    private val now: () -> Long = System::currentTimeMillis,
    logLevel: LogLevel = LogLevel.Warn,
) : ViewModel() {

    private val log = YaloLog(LOG_NAME, logLevel)

    private val imageNamePatterns: List<Regex> = allowedImageNames.mapNotNull { pattern -> patternOf(pattern) }

    var uiState: ChatUiState by mutableStateOf(
        ChatUiState(title = title, draft = savedState.get<String>(DRAFT_KEY).orEmpty()),
    )
        private set

    /** The voice note being recorded, or null when the microphone is idle. */
    var recording: VoiceRecording? by mutableStateOf(null)
        private set

    /** The voice note being listened to, or null when nothing is loaded. */
    var playback: VoicePlayback? by mutableStateOf(null)
        private set

    private var replyDeadline: Job? = null

    init {
        if (ephemeral) {
            // Said before anything reads, so the sweep below never takes the
            // conversation this chat is opening.
            openSessions.add(sessionId)
        }
        yaloMessageRepository.connect()
        viewModelScope.launch {
            // Only a conversation read back as empty is opened: storage failing
            // says nothing about whether the person has been here before, and
            // greeting them again in the middle of a conversation is worse than
            // not greeting them at all.
            loadMessages().onSuccess { stored ->
                if (stored.isEmpty()) {
                    openConversation()
                }
            }
        }
        viewModelScope.launch {
            yaloMessageRepository.messages().collect { message -> receive(message) }
        }
        viewModelScope.launch {
            hostMessages.collect { text -> send(text) }
        }
        viewModelScope.launch {
            clearRequests.collect { request -> startOver(request) }
        }
        viewModelScope.launch {
            // Each runs on its own, so a slow command never holds up the next.
            yaloMessageRepository.commandRequests().collect { request -> launch { runCommand(request) } }
        }
        viewModelScope.launch {
            voiceRepository.recording.collect { value -> recording = value }
        }
        viewModelScope.launch {
            voiceRepository.playback.collect { value -> playback = value }
        }
    }

    fun onDraftChange(value: String) {
        savedState[DRAFT_KEY] = value
        uiState = uiState.copy(draft = value)
    }

    /**
     * Sends whatever is waiting to go out, which is the recording when one is
     * being made and the typed message otherwise. The same button does both, so
     * which one it is is decided here rather than by the footer.
     */
    fun onSend() {
        if (recording != null) {
            sendRecording()
            return
        }
        val text = uiState.draft.trim()
        if (text.isEmpty()) {
            return
        }
        onDraftChange("")
        viewModelScope.launch {
            send(text)
        }
    }

    /**
     * Starts recording a voice note.
     *
     * Called only once the microphone has been granted, which the screen asks
     * for, because whether an app may record is a question only an activity can
     * put to the person.
     */
    fun onStartRecording() {
        voiceRepository.startRecording()
    }

    /** Throws the recording away without sending it. */
    fun onCancelRecording() {
        viewModelScope.launch {
            voiceRepository.cancelRecording()
        }
    }

    /** The alert saying a picture was turned away has been closed. */
    fun onImageRejectedDismissed() {
        uiState = uiState.copy(isImageRejected = false)
    }

    /**
     * Sends the picture the person picked out of the gallery.
     *
     * A copy is taken first, so the picture is in the conversation before it
     * has been anywhere and stays there once the gallery stops answering for
     * what was picked. What the channel is told is the id the upload answered
     * with, which is why the upload comes before the send rather than beside
     * it.
     */
    fun onImagePicked(uri: Uri) {
        viewModelScope.launch {
            if (!isAllowed(uri)) {
                uiState = uiState.copy(isImageRejected = true)
                return@launch
            }
            val picture = imageRepository.store(uri).getOrNull() ?: return@launch
            val content = contentOf(picture.fileName, picture.mediaType, picture.localPath)
                ?: return@launch
            chatMessageRepository.insert(
                ChatMessage(
                    role = MessageRole.User,
                    type = MessageType.Image,
                    timestamp = now(),
                    image = picture,
                ),
            ).onSuccess { stored ->
                refreshMessages()
                val media = mediaRepository.upload(content).getOrNull() ?: return@onSuccess
                yaloMessageRepository.send(
                    stored.copy(image = picture.copy(mediaUrl = media.id)),
                ).onSuccess {
                    waitForReply()
                }
            }
        }
    }

    private suspend fun isAllowed(uri: Uri): Boolean {
        if (imageSource == ImageSource.Screenshots && !isScreenshot(uri)) {
            log.info { "turned away a picture from outside the screenshot folders" }
            return false
        }
        if (allowedImageNames.isEmpty()) {
            return true
        }
        val name = imageRepository.fileNameOf(uri)
        if (name == null || imageNamePatterns.none { pattern -> pattern.matches(name) }) {
            log.info { "turned away a picture whose name is not allowed" }
            return false
        }
        return true
    }

    private fun patternOf(pattern: String): Regex? = try {
        Regex(pattern)
    } catch (error: PatternSyntaxException) {
        log.warn(error) { "ignoring allowed image name $pattern, it is not a valid pattern" }
        null
    }

    // A folder given by name alone matches wherever it sits.
    private suspend fun isScreenshot(uri: Uri): Boolean {
        val path = imageRepository.folderOf(uri) ?: return false
        return screenshotFolders.map { folder -> folder.trim('/') }.any { folder ->
            path.equals(folder, ignoreCase = true) || path.endsWith("/$folder", ignoreCase = true)
        }
    }

    /**
     * The picture of [message], read from the device when the copy is still
     * there and from the backend otherwise, or nothing when it is nowhere.
     *
     * Reading it is work for a background thread twice over, once to find the
     * file and once to turn it into something that can be drawn, so neither
     * lands on the thread the conversation is drawn on.
     */
    suspend fun imageOf(message: ChatMessage): ImageBitmap? {
        val picture: ImageAttachment = message.image ?: return null
        val file: File = fileOf(picture.localPath, picture.mediaUrl).getOrNull() ?: return null
        return withContext(Dispatchers.Default) { decodeImage(file)?.asImageBitmap() }
    }

    /**
     * The video of [message], downloaded, with its first frame to show before
     * it is played, or nothing when it cannot be fetched or read.
     */
    suspend fun videoOf(message: ChatMessage): VideoPreview? {
        val video: VideoAttachment = message.video ?: return null
        val file: File = fileOf(null, video.mediaUrl).getOrNull() ?: return null
        val frame = withContext(Dispatchers.Default) { decodeVideo(file) } ?: return null
        return VideoPreview(
            file = file,
            poster = frame.poster.asImageBitmap(),
            durationMillis = video.durationMillis.takeIf { millis -> millis > 0 } ?: frame.durationMillis,
        )
    }

    /**
     * The picture or video of a carousel card, downloaded and ready to draw, or
     * nothing when it cannot be fetched or read.
     */
    suspend fun carouselMediaOf(media: CarouselMedia): CarouselMediaPreview? {
        val file: File = fileOf(null, media.url).getOrNull() ?: return null
        return when (media.type) {
            CarouselMediaType.Image -> withContext(Dispatchers.Default) { decodeImage(file)?.asImageBitmap() }
                ?.let { picture -> CarouselMediaPreview.Image(picture) }

            CarouselMediaType.Video -> withContext(Dispatchers.Default) { decodeVideo(file) }
                ?.let { frame ->
                    CarouselMediaPreview.Video(
                        VideoPreview(file = file, poster = frame.poster.asImageBitmap(), durationMillis = frame.durationMillis),
                    )
                }
        }
    }

    /**
     * Plays [message], or pauses it when it is the one already playing.
     *
     * A note the person recorded is played from the recording itself. One the
     * channel sent is fetched first, and asking for it again costs one download
     * because the media repository keeps what it fetched.
     */
    fun onVoiceMessageToggled(message: ChatMessage) {
        val messageId = message.id ?: return
        val note = message.voice ?: return
        val current = playback
        if (current?.messageId == messageId && current.isPlaying) {
            voiceRepository.pausePlayback()
            return
        }
        viewModelScope.launch {
            fileOf(note.localPath, note.mediaUrl)
                .onSuccess { file -> voiceRepository.play(messageId, file) }
        }
    }

    /** Says a quick reply back to the channel, as if the person had typed it. */
    fun onQuickReply(text: String) {
        viewModelScope.launch {
            send(text)
        }
    }

    /**
     * Says a postback button of [message] back to the channel, as if the
     * person had typed it.
     *
     * The button stays on its message afterwards, highlighted as the one picked,
     * so the same one can be tapped again later in the conversation.
     */
    fun onPostback(message: ChatMessage, button: MessageButton) {
        viewModelScope.launch {
            val id = message.id
            val buttons = message.buttons.map { other -> other.copy(selected = other == button) }
            if (id != null && buttons != message.buttons) {
                chatMessageRepository.updateButtons(id, buttons).onSuccess { loadMessages() }
            }
            send(button.text)
        }
    }

    /**
     * Says a button on card [itemIndex] of a carousel back to the channel, as
     * if the person had typed it, and keeps it highlighted as the one picked
     * the same way [onPostback] does. Cards often share button texts, so the
     * card is what tells them apart.
     */
    fun onCarouselButton(message: ChatMessage, itemIndex: Int, button: MessageButton) {
        viewModelScope.launch {
            val id = message.id
            val carousel = message.carousel.mapIndexed { index, item ->
                item.copy(
                    buttons = item.buttons.map { other -> other.copy(selected = index == itemIndex && other == button) },
                )
            }
            if (id != null && carousel != message.carousel) {
                chatMessageRepository.updateCarousel(id, carousel).onSuccess { loadMessages() }
            }
            send(button.text)
        }
    }

    /**
     * Rates [message] with [rating], or takes the rating back when it is the
     * one already given.
     *
     * The rating is stored before it is sent, so the screen shows it at once,
     * and is put back as it was when the channel does not take it.
     */
    fun onFeedback(message: ChatMessage, rating: FeedbackRating) {
        val id = message.id ?: return
        val wiId = message.wiId ?: return
        val previous = message.feedback
        val next = rating.takeUnless { rating == previous }
        viewModelScope.launch {
            if (rate(id, next).isFailure) {
                return@launch
            }
            yaloMessageRepository.sendFeedback(wiId, next).onFailure { error ->
                log.warn(error) { "the channel did not take the feedback on $wiId" }
                rate(id, previous)
            }
        }
    }

    /**
     * Shows the storage the host just emptied and lets the channel speak first
     * again, as in a new chat. A chat that was already empty has been greeted,
     * so it is not greeted twice, unless the person logged out: whoever comes
     * next has never been greeted.
     */
    private suspend fun startOver(request: ClearRequest) {
        val hadMessages = uiState.messages.isNotEmpty()
        stopWaitingForReply()
        if (request == ClearRequest.Logout) {
            tokenRepository.clearSession()
            yaloMessageRepository.reconnect()
        }
        loadMessages().onSuccess { stored ->
            if (stored.isEmpty() && (hadMessages || request == ClearRequest.Logout)) {
                openConversation()
            }
        }
    }

    private suspend fun rate(id: Long, feedback: FeedbackRating?): Result<Unit> =
        chatMessageRepository.updateFeedback(id, feedback).onSuccess { loadMessages() }

    /**
     * Stores [text] as the person's own message, whether they typed it or the
     * host asked for it on their behalf. Both arrive the same way, so a host
     * message is as much part of the conversation as a typed one.
     */
    private suspend fun send(text: String) {
        val content = text.trim()
        if (content.isEmpty()) {
            return
        }
        chatMessageRepository.insert(
            ChatMessage(
                role = MessageRole.User,
                type = MessageType.Text,
                timestamp = now(),
                content = content,
            ),
        ).onSuccess { stored ->
            refreshMessages()
            // Nothing is coming back for a message the channel never took, so
            // the loader is only shown once it has been taken.
            yaloMessageRepository.send(stored).onSuccess {
                waitForReply()
            }
        }
    }

    /**
     * Finishes the recording, shows it, and sends it.
     *
     * The note is in the conversation before it has been anywhere, the same way
     * a typed message is, so the person sees what they recorded whatever the
     * network then does with it. What the channel is told is the id the upload
     * answered with, which is why the upload comes before the send rather than
     * beside it.
     */
    private fun sendRecording() {
        viewModelScope.launch {
            val note = voiceRepository.stopRecording().getOrNull() ?: return@launch
            val content = contentOf(note.fileName, note.mediaType, note.localPath) ?: return@launch
            chatMessageRepository.insert(
                ChatMessage(
                    role = MessageRole.User,
                    type = MessageType.Voice,
                    timestamp = now(),
                    voice = note,
                ),
            ).onSuccess { stored ->
                refreshMessages()
                val media = mediaRepository.upload(content).getOrNull() ?: return@onSuccess
                yaloMessageRepository.send(
                    stored.copy(voice = note.copy(mediaUrl = media.id)),
                ).onSuccess {
                    waitForReply()
                }
            }
        }
    }

    /** A file on the device as an upload, or nothing when it is no longer there. */
    private fun contentOf(fileName: String, mediaType: String, localPath: String?): MediaContent? {
        val file = onDevice(localPath) ?: return null
        return MediaContent(
            fileName = fileName,
            mimeType = mediaType,
            sizeBytes = file.length(),
            openStream = { file.inputStream() },
        )
    }

    /**
     * The file holding a message's media, from the device when the copy is
     * still there and the backend otherwise.
     */
    private suspend fun fileOf(localPath: String?, mediaUrl: String): Result<File> {
        val kept = onDevice(localPath)
        if (kept != null) {
            return Result.success(kept)
        }
        if (mediaUrl.isEmpty()) {
            return Result.failure(IOException("The file is nowhere to be read from"))
        }
        return mediaRepository.download(mediaUrl)
    }

    private fun onDevice(localPath: String?): File? =
        localPath?.let(::File)?.takeIf { file -> file.exists() }

    /** Stores what the channel said and shows it. */
    /**
     * Runs the host's handler for [request] and answers the channel with what
     * it returned. A command the host never registered gets no answer, the
     * same as on the web.
     */
    private suspend fun runCommand(request: CommandRequest) {
        val handler = commandHandlers(request.commandId)
        if (handler == null) {
            log.warn { "no handler registered for command ${request.commandId}" }
            return
        }
        val result = try {
            Result.success(handler(request.payload))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            log.error(error) { "command ${request.commandId} failed" }
            Result.failure(error)
        }
        yaloMessageRepository.answerCommand(request, result).onFailure { error ->
            log.error(error) { "could not answer command ${request.commandId}" }
        }
    }

    private suspend fun receive(message: ChatMessage) {
        chatMessageRepository.insert(message).onSuccess {
            stopWaitingForReply()
            refreshMessages()
        }
    }

    /**
     * Shows the loader until a reply turns up, and gives up after
     * [REPLY_TIMEOUT] so it cannot spin forever against a channel that went
     * quiet.
     *
     * Sending again starts the wait over rather than leaving the first send's
     * deadline in charge. A reply arriving ends it as well.
     */
    private fun waitForReply() {
        replyDeadline?.cancel()
        uiState = uiState.copy(isWaitingForReply = true)
        replyDeadline = viewModelScope.launch {
            delay(REPLY_TIMEOUT)
            uiState = uiState.copy(isWaitingForReply = false)
        }
    }

    private fun stopWaitingForReply() {
        replyDeadline?.cancel()
        replyDeadline = null
        uiState = uiState.copy(isWaitingForReply = false)
    }

    /** The chat is on screen again, so the line to the channel goes back up. */
    fun onScreenShown() {
        yaloMessageRepository.resume()
    }

    /**
     * The chat has left the screen, so the line is dropped.
     *
     * Behind an app the person has put away the system takes the socket, and
     * opening another one gets nowhere and costs battery. Whatever was written
     * meanwhile is kept and goes out when they come back.
     *
     * The microphone and the speaker go with it. Recording somebody who has
     * gone to another app is not something to do quietly, and a voice note
     * talking on from behind a screen they have left is not either.
     */
    fun onScreenHidden() {
        yaloMessageRepository.pause()
        voiceRepository.pausePlayback()
        viewModelScope.launch {
            voiceRepository.cancelRecording()
        }
    }

    override fun onCleared() {
        yaloMessageRepository.close()
        voiceRepository.release()
        endSession()
    }

    /**
     * Forgets what the sessions of earlier runs of the app left behind.
     *
     * An app is one process, so a session that stored an ephemeral token in an
     * earlier run and is not open now is one nothing is coming back for. It
     * runs whatever mode this chat is in, because an app that has moved off
     * ephemeral is the one case where nothing else would ever reach them.
     *
     * Whose job it is to call this, and how often, belongs to whoever builds
     * the chat. It must come after a chat has said it is open, which building
     * one does.
     */
    fun sweepAbandonedSessions() {
        sessionScope.launch {
            val abandoned: List<String> =
                (tokenRepository.ephemeralSessions() - openSessions).toList()
            if (abandoned.isEmpty()) {
                return@launch
            }
            forget(abandoned)
        }
    }

    /**
     * Says this conversation is over, and forgets it if it was ephemeral.
     *
     * The conversation is over rather than merely off screen: this is not
     * reached for a rotation, which keeps the view model.
     */
    private fun endSession() {
        if (!ephemeral) {
            return
        }
        openSessions.remove(sessionId)
        sessionScope.launch {
            forget(listOf(sessionId))
        }
    }

    /**
     * The stored token is what says a session was ephemeral, so it goes last:
     * anything that fails before it leaves a session the next run finds again
     * rather than one nothing will ever come back to.
     */
    private suspend fun forget(sessionIds: List<String>) {
        if (chatMessageRepository.deleteSessions(sessionIds).isFailure) {
            return
        }
        for (id in sessionIds) {
            sessionFiles(id).deleteRecursively()
        }
        tokenRepository.deleteSessions(sessionIds)
    }

    /**
     * Says the chat has been opened, and what it was opened from, so the
     * channel can speak before the person does.
     *
     * The loader goes up the same way it does for a sent message, because from
     * here on the chat is waiting on the channel either way.
     */
    private suspend fun openConversation() {
        yaloMessageRepository.requestGuidanceCard(openContext).onSuccess {
            waitForReply()
        }
    }

    private fun refreshMessages() {
        viewModelScope.launch {
            loadMessages()
        }
    }

    private suspend fun loadMessages(): Result<List<ChatMessage>> =
        chatMessageRepository.messages().onSuccess { stored ->
            val offering: ChatMessage? = offeringQuickReplies(stored)
            uiState = uiState.copy(
                messages = stored,
                quickReplies = offering?.quickReplies.orEmpty(),
                quickRepliesMessageId = offering?.id,
                isWelcome = welcomeMessageType == WelcomeMessageType.VerticalQuickReplies &&
                    stored.singleOrNull()?.role == MessageRole.Agent,
            )
        }

    /**
     * The message whose quick replies are still worth offering, if any.
     *
     * Only what the channel has said since the person last spoke counts:
     * answering moves the conversation on, so the offer before it is over. The
     * newest message comes first, which is why the search stops rather than
     * starts at the person.
     */
    private fun offeringQuickReplies(messages: List<ChatMessage>): ChatMessage? = messages
        .takeWhile { message -> message.role != MessageRole.User }
        .firstOrNull { message -> message.quickReplies.isNotEmpty() }

    companion object {

        private const val DRAFT_KEY = "yalo-chat-draft"

        private const val LOG_NAME = "Chat"

        private val swept = AtomicBoolean(false)

        /** The ephemeral conversations open in this run of the app. */
        private val openSessions: MutableSet<String> = ConcurrentHashMap.newKeySet()

        /** How long the loader waits before deciding no reply is coming. */
        private val REPLY_TIMEOUT = 45.seconds

        fun factory(
            context: Context,
            client: YaloChatClient,
            session: ChatSession,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val dependencies = ChatDependencies(context, client.config, session)
                val viewModel = ChatViewModel(
                    title = client.config.channelName,
                    chatMessageRepository = dependencies.chatMessages,
                    yaloMessageRepository = dependencies.yaloMessages,
                    savedState = createSavedStateHandle(),
                    mediaRepository = dependencies.media,
                    voiceRepository = dependencies.voice,
                    imageRepository = dependencies.images,
                    tokenRepository = dependencies.auth,
                    sessionId = session.id,
                    ephemeral = client.config.sessionMode == SessionMode.Ephemeral,
                    sessionFiles = dependencies.sessionFiles,
                    sessionScope = dependencies.scope,
                    hostMessages = client.outgoingTextMessages,
                    clearRequests = client.clearRequests,
                    openContext = client.config.openContext,
                    welcomeMessageType = client.config.welcomeMessageType,
                    imageSource = client.config.imageSource,
                    screenshotFolders = client.config.screenshotFolders,
                    allowedImageNames = client.config.allowedImageNames,
                    commandHandlers = client::commandHandler,
                    logLevel = client.config.logLevel,
                )
                // Once a run of the app, from whichever chat opens first.
                if (swept.compareAndSet(false, true)) {
                    viewModel.sweepAbandonedSessions()
                }
                viewModel
            }
        }
    }
}
