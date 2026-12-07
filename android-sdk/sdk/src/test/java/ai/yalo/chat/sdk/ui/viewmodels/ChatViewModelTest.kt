// Copyright (c) Yalochat, Inc. All rights reserved.
package ai.yalo.chat.sdk.ui.viewmodels

import ai.yalo.chat.sdk.ClearRequest
import ai.yalo.chat.sdk.CommandHandler
import ai.yalo.chat.sdk.ImageSource
import ai.yalo.chat.sdk.WelcomeMessageType
import ai.yalo.chat.sdk.data.repositories.chatmessage.FakeChatMessageRepository
import ai.yalo.chat.sdk.data.repositories.image.FakeImageRepository
import ai.yalo.chat.sdk.data.repositories.token.FakeTokenRepository
import ai.yalo.chat.sdk.data.repositories.media.FakeMediaRepository
import ai.yalo.chat.sdk.data.repositories.voice.FakeVoiceRepository
import ai.yalo.chat.sdk.data.repositories.yalomessage.YaloMessageRepository
import ai.yalo.chat.sdk.domain.models.ChatMessage
import ai.yalo.chat.sdk.domain.models.CommandRequest
import ai.yalo.chat.sdk.domain.models.FeedbackRating
import ai.yalo.chat.sdk.domain.models.ImageAttachment
import ai.yalo.chat.sdk.domain.models.MessageButton
import ai.yalo.chat.sdk.domain.models.MessageButtonType
import ai.yalo.chat.sdk.domain.models.MessageRole
import ai.yalo.chat.sdk.domain.models.MessageType
import ai.yalo.chat.sdk.domain.models.VideoAttachment
import ai.yalo.chat.sdk.domain.models.CarouselItem
import ai.yalo.chat.sdk.domain.models.CarouselMedia
import ai.yalo.chat.sdk.domain.models.CarouselMediaType
import ai.yalo.chat.sdk.ui.carousel.CarouselMediaPreview
import ai.yalo.chat.sdk.domain.models.VoiceNote
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Rule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.rules.TemporaryFolder
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowMediaMetadataRetriever
import java.io.File
import java.io.IOException
import kotlin.time.Duration.Companion.seconds

@RunWith(RobolectricTestRunner::class)
class ChatViewModelTest {

    private val chatMessageRepository = FakeChatMessageRepository()
    private val yaloMessageRepository = FakeYaloMessageRepository()
    private val mediaRepository = FakeMediaRepository()
    private val voiceRepository = FakeVoiceRepository()
    private val imageRepository = FakeImageRepository()
    private val tokenRepository = FakeTokenRepository()
    private val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val sessionsDir: File = File.createTempFile("sessions", "").also {
        it.delete()
        it.mkdirs()
    }
    private val scheduler = TestCoroutineScheduler()

    @get:Rule
    val folder = TemporaryFolder()
    private val hostMessages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    private val clearRequests = MutableSharedFlow<ClearRequest>(extraBufferCapacity = 8)

    @Before
    fun useATestDispatcher() {
        Dispatchers.setMain(UnconfinedTestDispatcher(scheduler))
    }

    @After
    fun releaseTheTestDispatcher() {
        Dispatchers.resetMain()
    }

    @After
    fun forgetTheVideos() {
        ShadowMediaMetadataRetriever.reset()
    }

    @Test
    fun showsTheChannelNameItWasBuiltWith() {
        val viewModel = chatViewModel(title = "Support")

        assertEquals("Support", viewModel.uiState.title)
    }

    @Test
    fun reportsWhatTheUserIsTyping() {
        val viewModel = chatViewModel()

        viewModel.onDraftChange("Hel")
        viewModel.onDraftChange("Hello")

        assertEquals("Hello", viewModel.uiState.draft)
    }

    @Test
    fun emptiesTheInputOnceTheDraftIsSent() {
        val viewModel = chatViewModel()
        viewModel.onDraftChange("Hello")

        viewModel.onSend()

        assertEquals("", viewModel.uiState.draft)
    }

    @Test
    fun leavesADraftOfOnlySpaceAlone() {
        val viewModel = chatViewModel()
        viewModel.onDraftChange("   ")

        viewModel.onSend()

        assertEquals("   ", viewModel.uiState.draft)
        assertEquals(emptyList<String>(), viewModel.uiState.messages.map { it.content })
    }

    @Test
    fun readsBackAHalfTypedMessageAfterBeingRecreated() {
        val savedState = SavedStateHandle()
        chatViewModel(savedState = savedState).onDraftChange("Half typed")

        val recreated = chatViewModel(savedState = savedState)

        assertEquals("Half typed", recreated.uiState.draft)
    }

    @Test
    fun keepsWhatTheUserSent() {
        val viewModel = chatViewModel()
        viewModel.onDraftChange("Hello")

        viewModel.onSend()

        val sent = viewModel.uiState.messages.single()
        assertEquals(listOf("Hello", MessageRole.User, MessageType.Text, SENT_AT), listOf(sent.content, sent.role, sent.type, sent.timestamp))
    }

    @Test
    fun sendsWithoutTheSpaceAroundWhatWasTyped() {
        val viewModel = chatViewModel()
        viewModel.onDraftChange("  Hello  ")

        viewModel.onSend()

        assertEquals("Hello", viewModel.uiState.messages.single().content)
    }

    @Test
    fun showsTheNewestMessageFirst() {
        val viewModel = chatViewModel()

        viewModel.onDraftChange("First")
        viewModel.onSend()
        viewModel.onDraftChange("Second")
        viewModel.onSend()

        assertEquals(listOf("Second", "First"), viewModel.uiState.messages.map { it.content })
    }

    @Test
    fun startsWithWhatWasAlreadyStored() {
        val viewModel = chatViewModel()
        viewModel.onDraftChange("Hello")
        viewModel.onSend()

        val reopened = chatViewModel()

        assertEquals(listOf("Hello"), reopened.uiState.messages.map { it.content })
    }

    @Test
    fun showsNoMessagesWhenStorageIsBroken() {
        chatMessageRepository.failure = IllegalStateException("storage is gone")
        val viewModel = chatViewModel()

        viewModel.onDraftChange("Hello")
        viewModel.onSend()

        assertEquals(emptyList<String>(), viewModel.uiState.messages.map { it.content })
        assertEquals("", viewModel.uiState.draft)
    }

    @Test
    fun waitsForAReplyOnceAMessageIsSent() {
        val viewModel = chatViewModel()
        viewModel.onDraftChange("Hello")

        viewModel.onSend()

        assertTrue(viewModel.uiState.isWaitingForReply)
    }

    @Test
    fun waitsForNoReplyOnAConversationItOnlyPickedUpAgain() {
        alreadyStored(answer("Where were we?"))

        assertFalse(chatViewModel().uiState.isWaitingForReply)
    }

    @Test
    fun givesUpWaitingWhenNoReplyArrivesInTime() {
        val viewModel = chatViewModel()
        viewModel.onDraftChange("Hello")
        viewModel.onSend()

        scheduler.advanceTimeBy(45.seconds)
        scheduler.runCurrent()

        assertFalse(viewModel.uiState.isWaitingForReply)
    }

    @Test
    fun keepsWaitingUntilTheTimeIsUp() {
        val viewModel = chatViewModel()
        viewModel.onDraftChange("Hello")
        viewModel.onSend()

        scheduler.advanceTimeBy(44.seconds)
        scheduler.runCurrent()

        assertTrue(viewModel.uiState.isWaitingForReply)
    }

    @Test
    fun startsTheWaitOverWhenAnotherMessageIsSent() {
        val viewModel = chatViewModel()
        viewModel.onDraftChange("Hello")
        viewModel.onSend()

        scheduler.advanceTimeBy(40.seconds)
        scheduler.runCurrent()
        viewModel.onDraftChange("Still there?")
        viewModel.onSend()
        scheduler.advanceTimeBy(10.seconds)
        scheduler.runCurrent()

        assertTrue(viewModel.uiState.isWaitingForReply)
    }

    @Test
    fun waitsForNothingWhenTheMessageWasNeverStored() {
        chatMessageRepository.failure = IllegalStateException("storage is gone")
        val viewModel = chatViewModel()
        viewModel.onDraftChange("Hello")

        viewModel.onSend()

        assertFalse(viewModel.uiState.isWaitingForReply)
    }

    @Test
    fun keepsWhatTheHostAskedToSend() {
        val viewModel = chatViewModel()

        hostMessages.tryEmit("Sent by the app")

        val sent = viewModel.uiState.messages.single()
        assertEquals(
            listOf("Sent by the app", MessageRole.User, MessageType.Text),
            listOf(sent.content, sent.role, sent.type),
        )
    }

    @Test
    fun waitsForAReplyToWhatTheHostSent() {
        val viewModel = chatViewModel()

        hostMessages.tryEmit("Sent by the app")

        assertTrue(viewModel.uiState.isWaitingForReply)
    }

    @Test
    fun sendsNothingWhenTheHostAsksForOnlySpace() {
        val viewModel = chatViewModel()

        hostMessages.tryEmit("   ")

        assertEquals(emptyList<String>(), viewModel.uiState.messages.map { it.content })
        assertEquals(emptyList<String>(), yaloMessageRepository.sent.map { it.content })
    }

    @Test
    fun leavesAHalfTypedDraftAloneWhenTheHostSends() {
        val viewModel = chatViewModel()
        viewModel.onDraftChange("Typing this")

        hostMessages.tryEmit("Sent by the app")

        assertEquals("Typing this", viewModel.uiState.draft)
        assertEquals(listOf("Sent by the app"), viewModel.uiState.messages.map { it.content })
    }

    @Test
    fun opensTheLineToTheChannelAsSoonAsTheChatIsShown() {
        chatViewModel()

        assertTrue(yaloMessageRepository.isOpen)
    }

    @Test
    fun dropsTheLineWhenTheChatLeavesTheScreen() {
        val viewModel = chatViewModel()

        viewModel.onScreenHidden()

        assertFalse(yaloMessageRepository.isOpen)
    }

    @Test
    fun opensTheLineAgainWhenTheChatComesBack() {
        val viewModel = chatViewModel()
        viewModel.onScreenHidden()

        viewModel.onScreenShown()

        assertTrue(yaloMessageRepository.isOpen)
    }

    @Test
    fun endsTheConversationOnceTheChatIsGone() {
        val store = ViewModelStore()
        store.put("chat", chatViewModel())

        store.clear()

        assertFalse(yaloMessageRepository.isOpen)
    }

    @Test
    fun sendsWhatTheUserWroteToTheChannel() {
        val viewModel = chatViewModel()
        viewModel.onDraftChange("Hello")

        viewModel.onSend()

        assertEquals(listOf("Hello"), yaloMessageRepository.sent.map { it.content })
    }

    @Test
    fun sendsTheStoredMessageSoTheChannelCanBeAnsweredAboutIt() {
        val viewModel = chatViewModel()
        viewModel.onDraftChange("Hello")

        viewModel.onSend()

        assertEquals(viewModel.uiState.messages.single().id, yaloMessageRepository.sent.single().id)
    }

    @Test
    fun sendsWhatTheHostAskedForToTheChannel() {
        chatViewModel()

        hostMessages.tryEmit("Sent by the app")

        assertEquals(listOf("Sent by the app"), yaloMessageRepository.sent.map { it.content })
    }

    @Test
    fun sendsNothingToTheChannelWhenTheMessageWasNeverStored() {
        chatMessageRepository.failure = IllegalStateException("storage is gone")
        val viewModel = chatViewModel()
        viewModel.onDraftChange("Hello")

        viewModel.onSend()

        assertEquals(emptyList<String>(), yaloMessageRepository.sent.map { it.content })
    }

    // A message that never left the device is not one anybody is about to
    // answer, so the loader has nothing to wait for.
    @Test
    fun waitsForNothingWhenTheChannelWouldNotTakeTheMessage() {
        yaloMessageRepository.failure = IllegalStateException("the line is down")
        val viewModel = chatViewModel()
        viewModel.onDraftChange("Hello")

        viewModel.onSend()

        assertFalse(viewModel.uiState.isWaitingForReply)
    }

    @Test
    fun stillShowsAMessageTheChannelWouldNotTake() {
        yaloMessageRepository.failure = IllegalStateException("the line is down")
        val viewModel = chatViewModel()
        viewModel.onDraftChange("Hello")

        viewModel.onSend()

        assertEquals(listOf("Hello"), viewModel.uiState.messages.map { it.content })
    }

    @Test
    fun showsWhatTheChannelAnswered() {
        val viewModel = chatViewModel()

        yaloMessageRepository.answer(answer("On its way"))

        assertEquals(listOf("On its way"), viewModel.uiState.messages.map { it.content })
        assertEquals(MessageRole.Agent, viewModel.uiState.messages.single().role)
    }

    @Test
    fun keepsWhatTheChannelAnsweredForTheNextTimeTheChatIsOpened() {
        chatViewModel()
        yaloMessageRepository.answer(answer("On its way"))

        val reopened = chatViewModel()

        assertEquals(listOf("On its way"), reopened.uiState.messages.map { it.content })
    }

    @Test
    fun stopsWaitingOnceTheChannelAnswers() {
        val viewModel = chatViewModel()
        viewModel.onDraftChange("Hello")
        viewModel.onSend()

        yaloMessageRepository.answer(answer("On its way"))

        assertFalse(viewModel.uiState.isWaitingForReply)
    }

    @Test
    fun keepsTheLoaderAwayOnceAnAnswerEndedTheWait() {
        val viewModel = chatViewModel()
        viewModel.onDraftChange("Hello")
        viewModel.onSend()
        yaloMessageRepository.answer(answer("On its way"))

        scheduler.advanceTimeBy(45.seconds)
        scheduler.runCurrent()

        assertFalse(viewModel.uiState.isWaitingForReply)
    }

    // The channel repeats a message when the line comes back, naming the same id.
    @Test
    fun showsAnAnswerTheChannelRepeatedOnlyOnce() {
        val viewModel = chatViewModel()

        yaloMessageRepository.answer(answer("On its way"))
        yaloMessageRepository.answer(answer("On its way"))

        assertEquals(listOf("On its way"), viewModel.uiState.messages.map { it.content })
    }

    @Test
    fun showsNoAnswerThatStorageWouldNotTake() {
        chatMessageRepository.failure = IllegalStateException("storage is gone")
        val viewModel = chatViewModel()

        yaloMessageRepository.answer(answer("On its way"))

        assertEquals(emptyList<String>(), viewModel.uiState.messages.map { it.content })
    }

    @Test
    fun offersTheAnswersTheChannelSuggested() {
        val viewModel = chatViewModel()

        yaloMessageRepository.answer(answer("Anything else?", buttons = listOf(reply("Yes"), reply("No"))))

        assertEquals(listOf("Yes", "No"), viewModel.uiState.quickReplies.map { it.text })
    }

    @Test
    fun namesTheMessageOfferingTheAnswers() {
        val viewModel = chatViewModel()

        yaloMessageRepository.answer(answer("Anything else?", buttons = listOf(reply("Yes"))))

        assertEquals(
            viewModel.uiState.messages.single().id,
            viewModel.uiState.quickRepliesMessageId,
        )
    }

    @Test
    fun offersNothingBeforeTheChannelSuggestsAnything() {
        val viewModel = chatViewModel()

        yaloMessageRepository.answer(answer("On its way"))

        assertEquals(emptyList<MessageButton>(), viewModel.uiState.quickReplies)
        assertEquals(null, viewModel.uiState.quickRepliesMessageId)
    }

    // Only the answers themselves are worth offering. A link goes somewhere
    // else, which is not the same as answering the question.
    @Test
    fun offersOnlyTheButtonsThatAnswerTheMessage() {
        val viewModel = chatViewModel()

        yaloMessageRepository.answer(
            answer(
                "Anything else?",
                buttons = listOf(
                    reply("Yes"),
                    MessageButton(text = "Open the store", type = MessageButtonType.Link),
                ),
            ),
        )

        assertEquals(listOf("Yes"), viewModel.uiState.quickReplies.map { it.text })
    }

    @Test
    fun offersTheAnswersOfTheLatestSuggestionOnly() {
        val viewModel = chatViewModel()

        yaloMessageRepository.answer(answer("Anything else?", wiId = "wi-1", buttons = listOf(reply("Yes"))))
        yaloMessageRepository.answer(answer("Still there?", wiId = "wi-2", buttons = listOf(reply("Here"))))

        assertEquals(listOf("Here"), viewModel.uiState.quickReplies.map { it.text })
    }

    @Test
    fun keepsOfferingTheAnswersWhenTheChannelSaysSomethingElseAfterThem() {
        val viewModel = chatViewModel()

        yaloMessageRepository.answer(answer("Anything else?", wiId = "wi-1", buttons = listOf(reply("Yes"))))
        yaloMessageRepository.answer(answer("Take your time", wiId = "wi-2"))

        assertEquals(listOf("Yes"), viewModel.uiState.quickReplies.map { it.text })
    }

    @Test
    fun stopsOfferingTheAnswersOnceThePersonAnswers() {
        val viewModel = chatViewModel()
        yaloMessageRepository.answer(answer("Anything else?", buttons = listOf(reply("Yes"))))

        viewModel.onDraftChange("No thanks")
        viewModel.onSend()

        assertEquals(emptyList<MessageButton>(), viewModel.uiState.quickReplies)
        assertEquals(null, viewModel.uiState.quickRepliesMessageId)
    }

    @Test
    fun welcomesWithTheChannelsFirstMessage() {
        val viewModel = chatViewModel(welcomeMessageType = WelcomeMessageType.VerticalQuickReplies)

        yaloMessageRepository.answer(answer("Hi there", buttons = listOf(reply("Yes"))))

        assertEquals(true, viewModel.uiState.isWelcome)
    }

    @Test
    fun stopsWelcomingOnceThePersonSendsSomething() {
        val viewModel = chatViewModel(welcomeMessageType = WelcomeMessageType.VerticalQuickReplies)
        yaloMessageRepository.answer(answer("Hi there", buttons = listOf(reply("Yes"))))

        viewModel.onDraftChange("Hello")
        viewModel.onSend()

        assertEquals(false, viewModel.uiState.isWelcome)
    }

    @Test
    fun stopsWelcomingOnceTheChannelSaysMore() {
        val viewModel = chatViewModel(welcomeMessageType = WelcomeMessageType.VerticalQuickReplies)

        yaloMessageRepository.answer(answer("Hi there", wiId = "wi-1"))
        yaloMessageRepository.answer(answer("How can I help?", wiId = "wi-2"))

        assertEquals(false, viewModel.uiState.isWelcome)
    }

    @Test
    fun doesNotWelcomeByDefault() {
        val viewModel = chatViewModel()

        yaloMessageRepository.answer(answer("Hi there", buttons = listOf(reply("Yes"))))

        assertEquals(false, viewModel.uiState.isWelcome)
    }

    @Test
    fun saysAChosenAnswerBackToTheChannel() {
        val viewModel = chatViewModel()
        yaloMessageRepository.answer(answer("Anything else?", buttons = listOf(reply("Yes"))))

        viewModel.onQuickReply("Yes")

        assertEquals(listOf("Yes"), yaloMessageRepository.sent.map { it.content })
        assertEquals(MessageRole.User, viewModel.uiState.messages.first().role)
    }

    @Test
    fun saysATappedButtonBackToTheChannel() {
        val viewModel = chatViewModel()
        yaloMessageRepository.answer(answer("Pick one", buttons = listOf(postback("Track order"))))

        viewModel.onPostback(viewModel.uiState.messages.first(), postback("Track order"))

        assertEquals(listOf("Track order"), yaloMessageRepository.sent.map { it.content })
        assertEquals(MessageRole.User, viewModel.uiState.messages.first().role)
    }

    @Test
    fun leavesTheButtonsOnTheMessageAfterOneIsTapped() {
        val viewModel = chatViewModel()
        yaloMessageRepository.answer(answer("Pick one", buttons = listOf(postback("Track order"))))

        viewModel.onPostback(viewModel.uiState.messages.first(), postback("Track order"))

        val offered = viewModel.uiState.messages.last().buttons.map { it.text }
        assertEquals(listOf("Track order"), offered)
    }

    @Test
    fun picksOnlyTheButtonThatWasTappedLast() {
        val viewModel = chatViewModel()
        yaloMessageRepository.answer(
            answer("Pick one", buttons = listOf(postback("Track order"), postback("Talk to us"))),
        )

        viewModel.onPostback(viewModel.uiState.messages.first(), postback("Track order"))
        val offered = viewModel.uiState.messages.last()
        viewModel.onPostback(offered, offered.buttons.last())

        val picked = viewModel.uiState.messages.last().buttons.filter { it.selected }.map { it.text }
        assertEquals(listOf("Talk to us"), picked)
    }

    @Test
    fun saysACarouselButtonBackToTheChannel() {
        val viewModel = chatViewModel()
        yaloMessageRepository.answer(carousel())
        val shown = viewModel.uiState.messages.first()

        viewModel.onCarouselButton(shown, 1, shown.carousel[1].buttons.first())

        assertEquals(listOf("Add to cart"), yaloMessageRepository.sent.map { it.content })
    }

    @Test
    fun picksOnlyTheCarouselButtonOnTheCardThatWasTapped() {
        val viewModel = chatViewModel()
        yaloMessageRepository.answer(carousel())
        val shown = viewModel.uiState.messages.first()

        viewModel.onCarouselButton(shown, 1, shown.carousel[1].buttons.first())

        val cards = viewModel.uiState.messages.last().carousel
        assertEquals(listOf(false, true), cards.map { card -> card.buttons.single().selected })
    }

    @Test
    fun waitsForAReplyToAChosenAnswer() {
        val viewModel = chatViewModel()

        viewModel.onQuickReply("Yes")

        assertTrue(viewModel.uiState.isWaitingForReply)
    }

    @Test
    fun leavesAHalfTypedDraftAloneWhenAnAnswerIsChosen() {
        val viewModel = chatViewModel()
        viewModel.onDraftChange("Typing this")

        viewModel.onQuickReply("Yes")

        assertEquals("Typing this", viewModel.uiState.draft)
    }

    @Test
    fun asksTheChannelToSpeakFirstOnAConversationWithNothingInIt() {
        chatViewModel()

        assertEquals(listOf(emptyMap<String, String>()), yaloMessageRepository.openedWith)
    }

    @Test
    fun tellsTheChannelWhatTheChatWasOpenedFrom() {
        chatViewModel(openContext = mapOf("source" to "product-page", "sku" to "123"))

        assertEquals(
            mapOf("source" to "product-page", "sku" to "123"),
            yaloMessageRepository.openedWith.single(),
        )
    }

    @Test
    fun leavesAConversationAlreadyUnderWayToCarryOn() {
        alreadyStored(answer("Where were we?"))

        chatViewModel()

        assertTrue(yaloMessageRepository.openedWith.isEmpty())
    }

    // Storage failing says nothing about whether the person has been here
    // before, and a greeting on top of a conversation reads as an answer to it.
    @Test
    fun saysNothingAboutTheOpenWhenStorageCannotBeRead() {
        chatMessageRepository.failure = IllegalStateException("storage is gone")

        chatViewModel()

        assertTrue(yaloMessageRepository.openedWith.isEmpty())
    }

    @Test
    fun waitsForTheChannelToSpeakFirst() {
        val viewModel = chatViewModel()

        assertTrue(viewModel.uiState.isWaitingForReply)
    }

    @Test
    fun doesNotWaitWhenTheChannelWouldNotTakeTheOpen() {
        yaloMessageRepository.failure = IllegalStateException("The line is down")

        val viewModel = chatViewModel()

        assertFalse(viewModel.uiState.isWaitingForReply)
    }

    @Test
    fun startsRecordingWhenTheMicrophoneIsGranted() {
        val viewModel = chatViewModel()

        viewModel.onStartRecording()

        assertEquals(1, voiceRepository.startCount)
        assertNotNull(viewModel.recording)
    }

    @Test
    fun throwsARecordingAwayWhenItIsCancelled() {
        val viewModel = chatViewModel()
        viewModel.onStartRecording()

        viewModel.onCancelRecording()

        assertEquals(1, voiceRepository.cancelCount)
        assertNull(viewModel.recording)
    }

    @Test
    fun showsARecordingInTheConversationAsSoonAsItIsFinished() {
        val viewModel = chatViewModel()
        voiceRepository.note = recorded()
        viewModel.onStartRecording()

        viewModel.onSend()

        val stored = viewModel.uiState.messages.single()
        assertEquals(MessageType.Voice, stored.type)
        assertEquals(MessageRole.User, stored.role)
        assertEquals(4_200L, stored.voice?.durationMillis)
    }

    @Test
    fun uploadsARecordingAndTellsTheChannelWhatTheUploadIsCalled() {
        val viewModel = chatViewModel()
        voiceRepository.note = recorded()
        mediaRepository.mediaId = "media-42"
        viewModel.onStartRecording()

        viewModel.onSend()

        assertEquals(listOf("voice-1.m4a"), mediaRepository.uploaded.map { it.fileName })
        assertEquals("media-42", yaloMessageRepository.sent.single().voice?.mediaUrl)
    }

    @Test
    fun keepsARecordingTheBackendWouldNotTakeInTheConversation() {
        val viewModel = chatViewModel()
        voiceRepository.note = recorded()
        mediaRepository.uploadFailure = RuntimeException("No room")
        viewModel.onStartRecording()

        viewModel.onSend()

        assertEquals(1, viewModel.uiState.messages.size)
        assertEquals(emptyList<ChatMessage>(), yaloMessageRepository.sent)
    }

    @Test
    fun sendsNothingWhenTheRecordingCameToNothing() {
        val viewModel = chatViewModel()
        voiceRepository.note = null
        viewModel.onStartRecording()

        viewModel.onSend()

        assertEquals(emptyList<ChatMessage>(), viewModel.uiState.messages)
        assertEquals(emptyList<ChatMessage>(), yaloMessageRepository.sent)
    }

    @Test
    fun sendsTheRecordingRatherThanTheDraftWhileTheMicrophoneIsRunning() {
        val viewModel = chatViewModel()
        voiceRepository.note = recorded()
        viewModel.onDraftChange("Half typed")
        viewModel.onStartRecording()

        viewModel.onSend()

        assertEquals(listOf(MessageType.Voice), viewModel.uiState.messages.map { it.type })
        assertEquals("Half typed", viewModel.uiState.draft)
    }

    @Test
    fun playsARecordingFromTheFileItWasMadeInto() {
        val recording = folder.newFile("voice-1.m4a")
        alreadyStored(voiceMessage(note = recorded(file = recording)))
        val viewModel = chatViewModel()

        viewModel.onVoiceMessageToggled(viewModel.uiState.messages.single())

        assertEquals(listOf(recording), voiceRepository.played.map { it.second })
        assertEquals(emptyList<String>(), mediaRepository.downloaded)
    }

    @Test
    fun fetchesANoteTheChannelSentBeforePlayingIt() {
        val fetched = folder.newFile("from-the-channel.m4a")
        mediaRepository.downloadedFile = fetched
        alreadyStored(
            voiceMessage(
                note = VoiceNote(durationMillis = 4_200, mediaUrl = "https://media.example.com/1"),
                role = MessageRole.Agent,
            ),
        )
        val viewModel = chatViewModel()

        viewModel.onVoiceMessageToggled(viewModel.uiState.messages.single())

        assertEquals(listOf("https://media.example.com/1"), mediaRepository.downloaded)
        assertEquals(listOf(fetched), voiceRepository.played.map { it.second })
    }

    @Test
    fun playsNothingWhenThereIsNowhereToPlayItFrom() {
        alreadyStored(voiceMessage(note = VoiceNote(durationMillis = 4_200)))
        val viewModel = chatViewModel()

        viewModel.onVoiceMessageToggled(viewModel.uiState.messages.single())

        assertEquals(emptyList<File>(), voiceRepository.played.map { it.second })
    }

    @Test
    fun pausesTheNoteThatIsAlreadyPlaying() {
        alreadyStored(voiceMessage(note = recorded()))
        val viewModel = chatViewModel()
        val message = viewModel.uiState.messages.single()
        viewModel.onVoiceMessageToggled(message)

        viewModel.onVoiceMessageToggled(message)

        assertEquals(1, voiceRepository.pauseCount)
        assertEquals(1, voiceRepository.played.size)
    }

    @Test
    fun showsAPictureInTheConversationAsSoonAsItIsPicked() {
        val viewModel = chatViewModel()
        imageRepository.picture = picked()

        viewModel.onImagePicked(GALLERY_URI)

        val stored = viewModel.uiState.messages.single()
        assertEquals(MessageType.Image, stored.type)
        assertEquals(MessageRole.User, stored.role)
        assertEquals("holiday.jpg", stored.image?.fileName)
    }

    @Test
    fun uploadsAPictureAndTellsTheChannelWhatTheUploadIsCalled() {
        val viewModel = chatViewModel()
        imageRepository.picture = picked()
        mediaRepository.mediaId = "media-7"

        viewModel.onImagePicked(GALLERY_URI)

        assertEquals(listOf("holiday.jpg"), mediaRepository.uploaded.map { it.fileName })
        assertEquals("media-7", yaloMessageRepository.sent.single().image?.mediaUrl)
    }

    @Test
    fun waitsForAReplyOnceAPictureIsSent() {
        val viewModel = chatViewModel()
        imageRepository.picture = picked()

        viewModel.onImagePicked(GALLERY_URI)

        assertTrue(viewModel.uiState.isWaitingForReply)
    }

    @Test
    fun keepsAPictureTheBackendWouldNotTakeInTheConversation() {
        val viewModel = chatViewModel()
        imageRepository.picture = picked()
        mediaRepository.uploadFailure = RuntimeException("No room")

        viewModel.onImagePicked(GALLERY_URI)

        assertEquals(1, viewModel.uiState.messages.size)
        assertEquals(emptyList<ChatMessage>(), yaloMessageRepository.sent)
    }

    @Test
    fun sendsNothingWhenTheDeviceWouldNotHandThePictureOver() {
        imageRepository.failure = IllegalStateException("the gallery said no")
        val viewModel = chatViewModel()

        viewModel.onImagePicked(GALLERY_URI)

        assertEquals(emptyList<ChatMessage>(), viewModel.uiState.messages)
        assertEquals(emptyList<ChatMessage>(), yaloMessageRepository.sent)
    }

    @Test
    fun takesAScreenshotWhereverThePhoneKeepsTheFolder() {
        imageRepository.folder = "DCIM/screenshots"
        val viewModel = chatViewModel(imageSource = ImageSource.Screenshots)

        imageRepository.picture = picked()

        viewModel.onImagePicked(GALLERY_URI)

        assertEquals(MessageType.Image, viewModel.uiState.messages.single().type)
    }

    @Test
    fun turnsAwayAPictureFromOutsideTheScreenshotsFolder() = runBlocking {
        imageRepository.folder = "DCIM/Camera"
        val viewModel = chatViewModel(imageSource = ImageSource.Screenshots)

        viewModel.onImagePicked(GALLERY_URI)

        assertTrue(viewModel.uiState.isImageRejected)
        assertEquals(emptyList<ChatMessage>(), viewModel.uiState.messages)
        assertEquals(emptyList<Uri>(), imageRepository.stored)
    }

    @Test
    fun takesAScreenshotFromAFolderTheAppNamed() {
        imageRepository.folder = "Pictures/Capturas"
        imageRepository.picture = picked()
        val viewModel = chatViewModel(
            imageSource = ImageSource.Screenshots,
            screenshotFolders = listOf("Screenshots", "Capturas"),
        )

        viewModel.onImagePicked(GALLERY_URI)

        assertEquals(1, viewModel.uiState.messages.size)
    }

    @Test
    fun turnsAwayAScreenshotFromAnotherPathThanTheOneNamed() {
        imageRepository.folder = "DCIM/Screenshots"
        val viewModel = chatViewModel(
            imageSource = ImageSource.Screenshots,
            screenshotFolders = listOf("Pictures/Screenshots"),
        )

        viewModel.onImagePicked(GALLERY_URI)

        assertTrue(viewModel.uiState.isImageRejected)
    }

    @Test
    fun turnsAwayAFolderThatOnlyEndsLikeTheOneNamed() {
        imageRepository.folder = "Pictures/OldScreenshots"
        val viewModel = chatViewModel(imageSource = ImageSource.Screenshots)

        viewModel.onImagePicked(GALLERY_URI)

        assertTrue(viewModel.uiState.isImageRejected)
    }

    @Test
    fun closingTheAlertTakesItAway() {
        imageRepository.fileName = "IMG_123.png"
        val viewModel = chatViewModel(allowedImageNames = listOf(".*\\.jpg"))
        viewModel.onImagePicked(GALLERY_URI)

        viewModel.onImageRejectedDismissed()

        assertFalse(viewModel.uiState.isImageRejected)
    }

    @Test
    fun takesAPictureWhoseNameIsAllowed() {
        imageRepository.fileName = "SCR_123.png"
        imageRepository.picture = picked()
        val viewModel = chatViewModel(allowedImageNames = listOf("""SCR_\d+(\.png)?"""))

        viewModel.onImagePicked(GALLERY_URI)

        assertEquals(1, viewModel.uiState.messages.size)
    }

    @Test
    fun turnsAwayAPictureWhoseNameIsNotAllowed() = runBlocking {
        imageRepository.fileName = "IMG_123.png"
        val viewModel = chatViewModel(allowedImageNames = listOf("""SCR_\d+\.png"""))

        viewModel.onImagePicked(GALLERY_URI)

        assertTrue(viewModel.uiState.isImageRejected)
        assertEquals(emptyList<Uri>(), imageRepository.stored)
    }

    @Test
    fun matchesTheWholeNameExtensionIncluded() {
        imageRepository.fileName = "SCR_123.png"
        val viewModel = chatViewModel(allowedImageNames = listOf("""SCR_\d+"""))

        viewModel.onImagePicked(GALLERY_URI)

        assertEquals(emptyList<Uri>(), imageRepository.stored)
    }

    @Test
    fun ignoresAnAllowedNameThatIsNotAPattern() {
        imageRepository.fileName = "SCR_123.png"
        imageRepository.picture = picked()
        val viewModel = chatViewModel(allowedImageNames = listOf("SCR_(", "SCR_.*"))

        viewModel.onImagePicked(GALLERY_URI)

        assertEquals(1, viewModel.uiState.messages.size)
    }

    @Test
    fun turnsAwayEveryPictureWhenNoAllowedNameIsAPattern() {
        val viewModel = chatViewModel(allowedImageNames = listOf("SCR_("))

        viewModel.onImagePicked(GALLERY_URI)

        assertEquals(emptyList<Uri>(), imageRepository.stored)
    }

    @Test
    fun turnsAwayAPictureWhenTheDeviceWillNotSayItsName() {
        imageRepository.fileName = null
        val viewModel = chatViewModel(allowedImageNames = listOf(".*"))

        viewModel.onImagePicked(GALLERY_URI)

        assertEquals(emptyList<Uri>(), imageRepository.stored)
    }

    @Test
    fun checksBothTheFolderAndTheName() {
        imageRepository.folder = "DCIM/Camera"
        val viewModel = chatViewModel(imageSource = ImageSource.Screenshots, allowedImageNames = listOf(".*"))

        viewModel.onImagePicked(GALLERY_URI)

        assertEquals(emptyList<Uri>(), imageRepository.stored)
    }

    @Test
    fun turnsAwayAPictureWhenTheDeviceWillNotSayWhereItCameFrom() {
        imageRepository.folder = null
        val viewModel = chatViewModel(imageSource = ImageSource.Screenshots)

        viewModel.onImagePicked(GALLERY_URI)

        assertEquals(emptyList<ChatMessage>(), viewModel.uiState.messages)
    }

    @Test
    fun takesAPictureFromAnyFolderByDefault() {
        imageRepository.folder = null
        val viewModel = chatViewModel()

        imageRepository.picture = picked()

        viewModel.onImagePicked(GALLERY_URI)

        assertEquals(1, viewModel.uiState.messages.size)
    }

    @Test
    fun readsAPictureTheUserSentFromTheCopyKeptOnTheDevice() = runBlocking {
        alreadyStored(imageMessage(picked()))
        val viewModel = chatViewModel()

        assertNotNull(viewModel.imageOf(viewModel.uiState.messages.single()))
        assertEquals(emptyList<String>(), mediaRepository.downloaded)
    }

    @Test
    fun fetchesAPictureTheChannelSentBeforeShowingIt() = runBlocking {
        mediaRepository.downloadedFile = folder.newFile("from-the-channel.png")
            .apply { writeBytes(ByteArray(4_096)) }
        alreadyStored(
            imageMessage(
                ImageAttachment(mediaUrl = "https://media.example.com/shirt.png"),
                role = MessageRole.Agent,
            ),
        )
        val viewModel = chatViewModel()

        assertNotNull(viewModel.imageOf(viewModel.uiState.messages.single()))
        assertEquals(listOf("https://media.example.com/shirt.png"), mediaRepository.downloaded)
    }

    @Test
    fun readsNoPictureWhenThereIsNowhereToReadItFrom() = runBlocking {
        alreadyStored(imageMessage(ImageAttachment()))
        val viewModel = chatViewModel()

        assertNull(viewModel.imageOf(viewModel.uiState.messages.single()))
    }

    @Test
    fun readsNoPictureForAMessageThatCarriesNone() = runBlocking {
        val viewModel = chatViewModel()

        assertNull(viewModel.imageOf(answer("On its way")))
    }

    @Test
    fun fetchesAVideoTheChannelSentAndReadsItsFirstFrame() = runBlocking {
        mediaRepository.downloadedFile = playableVideo(durationMillis = "9000")
        alreadyStored(videoMessage(VideoAttachment(mediaUrl = "https://media.example.com/setup.mp4", durationMillis = 42_500)))
        val viewModel = chatViewModel()

        val preview = viewModel.videoOf(viewModel.uiState.messages.single())

        assertNotNull(preview?.poster)
        assertEquals(42_500L, preview?.durationMillis)
        assertEquals(listOf("https://media.example.com/setup.mp4"), mediaRepository.downloaded)
    }

    @Test
    fun takesTheLengthFromTheVideoWhenTheChannelDidNotSayIt() = runBlocking {
        mediaRepository.downloadedFile = playableVideo(durationMillis = "9000")
        alreadyStored(videoMessage(VideoAttachment(mediaUrl = "https://media.example.com/setup.mp4")))
        val viewModel = chatViewModel()

        assertEquals(9_000L, viewModel.videoOf(viewModel.uiState.messages.single())?.durationMillis)
    }

    @Test
    fun readsNoVideoWhenTheDownloadIsNotOne() = runBlocking {
        mediaRepository.downloadedFile = folder.newFile("not-a-video.mp4")
        alreadyStored(videoMessage(VideoAttachment(mediaUrl = "https://media.example.com/setup.mp4")))
        val viewModel = chatViewModel()

        assertNull(viewModel.videoOf(viewModel.uiState.messages.single()))
    }

    @Test
    fun readsNoVideoWhenThereIsNowhereToReadItFrom() = runBlocking {
        alreadyStored(videoMessage(VideoAttachment()))
        val viewModel = chatViewModel()

        assertNull(viewModel.videoOf(viewModel.uiState.messages.single()))
    }

    @Test
    fun readsNoVideoForAMessageThatCarriesNone() = runBlocking {
        val viewModel = chatViewModel()

        assertNull(viewModel.videoOf(answer("On its way")))
    }

    @Test
    fun stopsTheMicrophoneAndTheSpeakerWhenTheChatLeavesTheScreen() {
        val viewModel = chatViewModel()
        viewModel.onStartRecording()

        viewModel.onScreenHidden()

        assertEquals(1, voiceRepository.cancelCount)
        assertEquals(1, voiceRepository.pauseCount)
    }

    /**
     * A finished recording, with the file really on disk, because the chat only
     * uploads what it can still read.
     */
    private fun recorded(file: File = folder.newFile("voice-1.m4a")): VoiceNote {
        file.writeBytes(ByteArray(2_048))
        return VoiceNote(
            durationMillis = 4_200,
            amplitudes = listOf(0.1f, 0.9f),
            mediaType = "audio/mp4",
            fileName = "voice-1.m4a",
            byteCount = file.length(),
            localPath = file.absolutePath,
        )
    }

    /**
     * A picked picture, with the copy really on disk, because the chat only
     * uploads what it can still read.
     */
    private fun picked(file: File = folder.newFile("image-1.jpg")): ImageAttachment {
        file.writeBytes(ByteArray(4_096))
        return ImageAttachment(
            mediaType = "image/jpeg",
            fileName = "holiday.jpg",
            byteCount = file.length(),
            localPath = file.absolutePath,
        )
    }

    private fun imageMessage(
        picture: ImageAttachment,
        role: MessageRole = MessageRole.User,
    ): ChatMessage = ChatMessage(
        role = role,
        type = MessageType.Image,
        timestamp = SENT_AT,
        wiId = if (role == MessageRole.Agent) "wi-image" else null,
        image = picture,
    )

    @Test
    fun fetchesTheVideoOfACarouselCard() = runBlocking {
        mediaRepository.downloadedFile = playableVideo(durationMillis = "9000")
        val viewModel = chatViewModel()

        val preview = viewModel.carouselMediaOf(CarouselMedia(CarouselMediaType.Video, "https://media.example.com/promo.mp4"))

        assertEquals(9_000L, (preview as? CarouselMediaPreview.Video)?.preview?.durationMillis)
        assertEquals(listOf("https://media.example.com/promo.mp4"), mediaRepository.downloaded)
    }

    @Test
    fun fetchesThePictureOfACarouselCard() = runBlocking {
        mediaRepository.downloadedFile = folder.newFile("cola.png").apply { writeBytes(ByteArray(4_096)) }
        val viewModel = chatViewModel()

        val preview = viewModel.carouselMediaOf(CarouselMedia(CarouselMediaType.Image, "https://media.example.com/cola.png"))

        assertTrue(preview is CarouselMediaPreview.Image)
    }

    @Test
    fun readsNoCarouselMediaWhenTheDownloadIsNotWhatTheCardSays() = runBlocking {
        mediaRepository.downloadedFile = folder.newFile("not-a-video.mp4")
        val viewModel = chatViewModel()

        assertNull(viewModel.carouselMediaOf(CarouselMedia(CarouselMediaType.Video, "https://media.example.com/promo.mp4")))
    }

    @Test
    fun readsNoCarouselMediaWhenThereIsNowhereToReadItFrom() = runBlocking {
        val viewModel = chatViewModel()

        assertNull(viewModel.carouselMediaOf(CarouselMedia(CarouselMediaType.Image, "")))
    }

    private fun carousel(): ChatMessage = ChatMessage(
        role = MessageRole.Agent,
        type = MessageType.Carousel,
        timestamp = SENT_AT,
        wiId = "wi-carousel",
        carousel = listOf("Cola", "Water").map { title ->
            CarouselItem(title = title, buttons = listOf(postback("Add to cart")))
        },
    )

    private fun videoMessage(video: VideoAttachment): ChatMessage = ChatMessage(
        role = MessageRole.Agent,
        type = MessageType.Video,
        timestamp = SENT_AT,
        wiId = "wi-video",
        video = video,
    )

    private fun playableVideo(durationMillis: String): File {
        val file = folder.newFile("setup.mp4")
        ShadowMediaMetadataRetriever.addFrame(file.absolutePath, 0, Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888))
        ShadowMediaMetadataRetriever.addMetadata(file.absolutePath, MediaMetadataRetriever.METADATA_KEY_DURATION, durationMillis)
        return file
    }

    private fun voiceMessage(
        note: VoiceNote,
        role: MessageRole = MessageRole.User,
    ): ChatMessage = ChatMessage(
        role = role,
        type = MessageType.Voice,
        timestamp = SENT_AT,
        wiId = if (role == MessageRole.Agent) "wi-voice" else null,
        voice = note,
    )

    private fun reply(text: String): MessageButton = MessageButton(text = text)

    private fun postback(text: String): MessageButton =
        MessageButton(text = text, type = MessageButtonType.Postback)

    @Test
    fun keepsTheRatingThePersonGaveAReply() {
        alreadyStored(answer("How can I help?"))
        val viewModel = chatViewModel()

        viewModel.onFeedback(viewModel.uiState.messages.single(), FeedbackRating.ThumbsUp)

        assertEquals(FeedbackRating.ThumbsUp, viewModel.uiState.messages.single().feedback)
        assertEquals(listOf("wi-1" to FeedbackRating.ThumbsUp), yaloMessageRepository.feedback)
    }

    @Test
    fun remembersARatingAfterTheChatIsOpenedAgain() {
        alreadyStored(answer("How can I help?"))
        val viewModel = chatViewModel()
        viewModel.onFeedback(viewModel.uiState.messages.single(), FeedbackRating.ThumbsDown)

        val reopened = chatViewModel()

        assertEquals(FeedbackRating.ThumbsDown, reopened.uiState.messages.single().feedback)
    }

    @Test
    fun takesARatingBackWhenThePersonPicksItAgain() {
        alreadyStored(answer("How can I help?"))
        val viewModel = chatViewModel()
        viewModel.onFeedback(viewModel.uiState.messages.single(), FeedbackRating.ThumbsUp)

        viewModel.onFeedback(viewModel.uiState.messages.single(), FeedbackRating.ThumbsUp)

        assertNull(viewModel.uiState.messages.single().feedback)
        assertEquals(
            listOf("wi-1" to FeedbackRating.ThumbsUp, "wi-1" to null),
            yaloMessageRepository.feedback,
        )
    }

    @Test
    fun switchesARatingToTheOtherThumb() {
        alreadyStored(answer("How can I help?"))
        val viewModel = chatViewModel()
        viewModel.onFeedback(viewModel.uiState.messages.single(), FeedbackRating.ThumbsUp)

        viewModel.onFeedback(viewModel.uiState.messages.single(), FeedbackRating.ThumbsDown)

        assertEquals(FeedbackRating.ThumbsDown, viewModel.uiState.messages.single().feedback)
        assertEquals("wi-1" to FeedbackRating.ThumbsDown, yaloMessageRepository.feedback.last())
    }

    @Test
    fun putsTheRatingBackWhenTheChannelDoesNotTakeIt() {
        alreadyStored(answer("How can I help?"))
        val viewModel = chatViewModel()
        viewModel.onFeedback(viewModel.uiState.messages.single(), FeedbackRating.ThumbsUp)
        yaloMessageRepository.feedbackFailure = IOException("the line is down")

        viewModel.onFeedback(viewModel.uiState.messages.single(), FeedbackRating.ThumbsDown)

        assertEquals(FeedbackRating.ThumbsUp, viewModel.uiState.messages.single().feedback)
    }

    @Test
    fun sendsNoRatingStorageCouldNotKeep() {
        alreadyStored(answer("How can I help?"))
        val viewModel = chatViewModel()
        val message = viewModel.uiState.messages.single()
        chatMessageRepository.failure = IllegalStateException("storage is gone")

        viewModel.onFeedback(message, FeedbackRating.ThumbsUp)

        assertEquals(emptyList<Pair<String, FeedbackRating?>>(), yaloMessageRepository.feedback)
    }

    @Test
    fun ratesNothingTheChannelDoesNotKnow() {
        val viewModel = chatViewModel()
        viewModel.onDraftChange("Hello")
        viewModel.onSend()

        viewModel.onFeedback(viewModel.uiState.messages.single(), FeedbackRating.ThumbsUp)

        assertNull(viewModel.uiState.messages.single().feedback)
        assertEquals(emptyList<Pair<String, FeedbackRating?>>(), yaloMessageRepository.feedback)
    }

    private fun answer(
        content: String,
        wiId: String = "wi-1",
        buttons: List<MessageButton> = emptyList(),
    ): ChatMessage = ChatMessage(
        role = MessageRole.Agent,
        type = MessageType.Text,
        timestamp = SENT_AT,
        wiId = wiId,
        content = content,
        buttons = buttons,
    )

    @Test
    fun forgetsASessionAnEarlierRunLeftBehind() {
        tokenRepository.ephemeralSessions.add("a-visit-nobody-is-coming-back-for")
        val viewModel = chatViewModel(sessionId = "this-chat")

        viewModel.sweepAbandonedSessions()
        settle()

        assertEquals(
            listOf("a-visit-nobody-is-coming-back-for"),
            chatMessageRepository.deletedSessions,
        )
    }

    @Test
    fun leavesTheConversationThatIsOpenAlone() {
        val viewModel = chatViewModel(sessionId = "this-chat", ephemeral = true)
        tokenRepository.ephemeralSessions.add("this-chat")

        viewModel.sweepAbandonedSessions()
        settle()

        assertEquals(emptyList<String>(), chatMessageRepository.deletedSessions)
    }

    @Test
    fun sweepsNothingWhenNoSessionEverLeftAnythingBehind() {
        val viewModel = chatViewModel(sessionId = "this-chat")

        viewModel.sweepAbandonedSessions()
        settle()

        assertEquals(emptyList<String>(), chatMessageRepository.deletedSessions)
        assertEquals(emptyList<String>(), tokenRepository.deletedSessions)
    }

    @Test
    fun forgetsAnEphemeralConversationAndItsFilesWhenItIsOver() {
        val kept = File(sessionsDir, "this-chat").also { it.mkdirs() }
        File(kept, "a-recording.m4a").writeText("sound")
        endChat(chatViewModel(sessionId = "this-chat", ephemeral = true))

        assertEquals(listOf("this-chat"), chatMessageRepository.deletedSessions)
        assertEquals(listOf("this-chat"), tokenRepository.deletedSessions)
        assertFalse(kept.exists())
    }

    @Test
    fun keepsAConversationThatIsRememberedWhenItIsOver() {
        val kept = File(sessionsDir, "this-chat").also { it.mkdirs() }
        endChat(chatViewModel(sessionId = "this-chat"))

        assertEquals(emptyList<String>(), chatMessageRepository.deletedSessions)
        assertTrue(kept.exists())
    }

    @Test
    fun keepsAConversationTheStorageCouldNotForget() {
        chatMessageRepository.failure = IOException("the database is gone")
        endChat(chatViewModel(sessionId = "this-chat", ephemeral = true))

        // Left for the next run to find, which the stored token is what marks.
        assertEquals(emptyList<String>(), tokenRepository.deletedSessions)
    }

    @Test
    fun runsTheCommandTheChannelAsksForAndAnswersWithItsResult() {
        chatViewModel(commands = mapOf("getStore" to { payload -> "store for $payload" }))

        yaloMessageRepository.askForCommand(CommandRequest("c-1", "getStore", "42"))

        assertEquals(listOf("c-1" to Result.success("store for 42")), yaloMessageRepository.commandAnswers)
    }

    @Test
    fun answersAFailedCommandWhenItsHandlerThrows() {
        chatViewModel(commands = mapOf("getStore" to { _ -> throw IllegalStateException("closed") }))

        yaloMessageRepository.askForCommand(CommandRequest("c-1", "getStore", ""))

        val (correlationId, result) = yaloMessageRepository.commandAnswers.single()
        assertEquals("c-1", correlationId)
        assertEquals("closed", result.exceptionOrNull()?.message)
    }

    @Test
    fun leavesACommandNobodyRegisteredUnanswered() {
        chatViewModel()

        yaloMessageRepository.askForCommand(CommandRequest("c-1", "getStore", ""))

        assertEquals(emptyList<Pair<String, Result<String>>>(), yaloMessageRepository.commandAnswers)
    }

    @Test
    fun runsTheNextCommandWhileASlowOneIsStillRunning() {
        val slow = CompletableDeferred<String>()
        chatViewModel(commands = mapOf("slow" to { _ -> slow.await() }, "fast" to { _ -> "done" }))

        yaloMessageRepository.askForCommand(CommandRequest("c-1", "slow", ""))
        yaloMessageRepository.askForCommand(CommandRequest("c-2", "fast", ""))

        assertEquals(listOf("c-2"), yaloMessageRepository.commandAnswers.map { it.first })
        slow.complete("finally")
        assertEquals(listOf("c-2", "c-1"), yaloMessageRepository.commandAnswers.map { it.first })
    }

    @Test
    fun clearingEmptiesTheConversationAndOpensItAgain() {
        alreadyStored(answer("Where were we?"))
        val viewModel = chatViewModel(openContext = mapOf("sku" to "37549996"))

        hostClears(ClearRequest.Messages)

        assertEquals(emptyList<String>(), viewModel.uiState.messages.map { it.content })
        assertEquals(listOf(mapOf("sku" to "37549996")), yaloMessageRepository.openedWith)
        assertTrue(viewModel.uiState.isWaitingForReply)
    }

    @Test
    fun clearingAnEmptyConversationDoesNotGreetTwice() {
        chatViewModel()

        hostClears(ClearRequest.Messages)

        assertEquals(1, yaloMessageRepository.openedWith.size)
    }

    @Test
    fun clearingKeepsTheSameConnection() {
        alreadyStored(answer("Where were we?"))
        chatViewModel()

        hostClears(ClearRequest.Messages)

        assertEquals(0, yaloMessageRepository.reconnections)
        assertEquals(0, tokenRepository.clears)
    }

    @Test
    fun keepsShowingTheConversationWhenStorageCannotBeReadAfterAClear() {
        alreadyStored(answer("Where were we?"))
        val viewModel = chatViewModel()
        chatMessageRepository.failure = IllegalStateException("storage is gone")

        clearRequests.tryEmit(ClearRequest.Messages)

        assertEquals(listOf("Where were we?"), viewModel.uiState.messages.map { it.content })
        assertEquals(emptyList<Map<String, String>>(), yaloMessageRepository.openedWith)
    }

    @Test
    fun loggingOutForgetsTheTokenAndReconnects() {
        alreadyStored(answer("Where were we?"))
        val viewModel = chatViewModel()

        hostClears(ClearRequest.Logout)

        assertEquals(emptyList<String>(), viewModel.uiState.messages.map { it.content })
        assertEquals(1, tokenRepository.clears)
        assertEquals(1, yaloMessageRepository.reconnections)
        assertEquals(listOf(emptyMap<String, String>()), yaloMessageRepository.openedWith)
    }

    @Test
    fun loggingOutGreetsTheNextPersonEvenWhenTheChatWasEmpty() {
        chatViewModel()

        hostClears(ClearRequest.Logout)

        assertEquals(2, yaloMessageRepository.openedWith.size)
    }

    /** Empties the storage and tells the chat, the way the client does. */
    private fun hostClears(request: ClearRequest) {
        runBlocking {
            chatMessageRepository.deleteAll()
        }
        clearRequests.tryEmit(request)
    }

    private fun chatViewModel(
        title: String = "Support",
        savedState: SavedStateHandle = SavedStateHandle(),
        openContext: Map<String, String> = emptyMap(),
        sessionId: String = "this-chat",
        ephemeral: Boolean = false,
        welcomeMessageType: WelcomeMessageType = WelcomeMessageType.None,
        commands: Map<String, CommandHandler> = emptyMap(),
        imageSource: ImageSource = ImageSource.All,
        screenshotFolders: List<String> = listOf("Screenshots"),
        allowedImageNames: List<String> = emptyList(),
    ): ChatViewModel = ChatViewModel(
        title = title,
        chatMessageRepository = chatMessageRepository,
        yaloMessageRepository = yaloMessageRepository,
        savedState = savedState,
        mediaRepository = mediaRepository,
        voiceRepository = voiceRepository,
        imageRepository = imageRepository,
        tokenRepository = tokenRepository,
        sessionId = sessionId,
        ephemeral = ephemeral,
        sessionFiles = { id -> File(sessionsDir, id) },
        sessionScope = sessionScope,
        hostMessages = hostMessages,
        clearRequests = clearRequests,
        openContext = openContext,
        welcomeMessageType = welcomeMessageType,
        imageSource = imageSource,
        screenshotFolders = screenshotFolders,
        allowedImageNames = allowedImageNames,
        commandHandlers = commands::get,
        now = { SENT_AT },
    )

    /** Takes the chat away for good, the way its host going away would. */
    private fun endChat(viewModel: ChatViewModel) {
        ViewModelStore().apply {
            put("chat", viewModel)
            clear()
        }
        settle()
    }

    /** Waits for the tidying up, which is handed to [sessionScope] and not awaited. */
    private fun settle() {
        runBlocking {
            for (work in sessionScope.coroutineContext.job.children.toList()) {
                work.join()
            }
        }
    }

    /** Puts [messages] in storage, the way an earlier visit would have left them. */
    private fun alreadyStored(vararg messages: ChatMessage) {
        runBlocking {
            for (message in messages) {
                chatMessageRepository.insert(message)
            }
        }
    }

    /**
     * Stands in for the channel so a test can say what it does without a socket.
     *
     * Set [failure] to make every send come back failed, which is how a test
     * asks what the screen does when the message never leaves the device.
     */
    private class FakeYaloMessageRepository(
        var failure: Throwable? = null,
    ) : YaloMessageRepository {

        val sent: MutableList<ChatMessage> = mutableListOf()

        /** The context of every open the chat asked the channel to answer. */
        val openedWith: MutableList<Map<String, String>> = mutableListOf()

        var isOpen: Boolean = false
            private set

        private val incoming = MutableSharedFlow<ChatMessage>(extraBufferCapacity = 8)

        override fun connect() {
            isOpen = true
        }

        override fun pause() {
            isOpen = false
        }

        override fun resume() {
            isOpen = true
        }

        var reconnections: Int = 0
            private set

        override suspend fun reconnect() {
            reconnections++
        }

        override fun messages(): Flow<ChatMessage> = incoming

        /** Has the channel say [message], the way the socket would. */
        fun answer(message: ChatMessage) {
            incoming.tryEmit(message)
        }

        override suspend fun send(message: ChatMessage): Result<Unit> {
            failure?.let { error -> return Result.failure(error) }
            sent.add(message)
            return Result.success(Unit)
        }

        override suspend fun requestGuidanceCard(openContext: Map<String, String>): Result<Unit> {
            failure?.let { error -> return Result.failure(error) }
            openedWith.add(openContext)
            return Result.success(Unit)
        }

        /** Every rating the chat sent, as the channel's message id and the rating. */
        val feedback: MutableList<Pair<String, FeedbackRating?>> = mutableListOf()

        /** Set to make only ratings come back failed. */
        var feedbackFailure: Throwable? = null

        override suspend fun sendFeedback(messageId: String, rating: FeedbackRating?): Result<Unit> {
            feedbackFailure?.let { error -> return Result.failure(error) }
            feedback.add(messageId to rating)
            return Result.success(Unit)
        }

        /** Every answer the chat gave a command, by correlation id. */
        val commandAnswers: MutableList<Pair<String, Result<String>>> = mutableListOf()

        private val commands = MutableSharedFlow<CommandRequest>(extraBufferCapacity = 8)

        override fun commandRequests(): Flow<CommandRequest> = commands

        /** Has the channel ask for [request], the way the socket would. */
        fun askForCommand(request: CommandRequest) {
            commands.tryEmit(request)
        }

        override suspend fun answerCommand(request: CommandRequest, result: Result<String>): Result<Unit> {
            commandAnswers.add(request.correlationId to result)
            return Result.success(Unit)
        }

        override fun close() {
            isOpen = false
        }
    }

    private companion object {
        const val SENT_AT = 1_700_000_000_000L

        val GALLERY_URI: Uri = Uri.parse("content://media/external/images/media/1")
    }
}
