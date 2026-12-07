// Copyright (c) Yalochat, Inc. All rights reserved.
package ai.yalo.chat.sdk.data.repositories.chatmessage

import ai.yalo.chat.sdk.data.datasources.chatmessage.ChatMessageDatabaseDataSource
import ai.yalo.chat.sdk.domain.models.CarouselItem
import ai.yalo.chat.sdk.domain.models.CarouselMedia
import ai.yalo.chat.sdk.domain.models.CarouselMediaType
import ai.yalo.chat.sdk.domain.models.ChatMessage
import ai.yalo.chat.sdk.domain.models.FeedbackRating
import ai.yalo.chat.sdk.domain.models.ImageAttachment
import ai.yalo.chat.sdk.domain.models.MessageButton
import ai.yalo.chat.sdk.domain.models.MessageButtonType
import ai.yalo.chat.sdk.domain.models.MessageRole
import ai.yalo.chat.sdk.domain.models.MessageStatus
import ai.yalo.chat.sdk.domain.models.MessageType
import ai.yalo.chat.sdk.domain.models.VideoAttachment
import ai.yalo.chat.sdk.domain.models.VoiceNote
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class ChatMessageRepositoryLocalTest {

    private val database = ChatMessageDatabaseDataSource(RuntimeEnvironment.getApplication(), name = null)

    @After
    fun closeDatabase() {
        database.close()
    }

    @Test
    fun givesAStoredMessageAnIdItDidNotHaveBefore() = runBlocking {
        val stored = repository().insert(userMessage("Hello")).getOrThrow()

        assertNotNull(stored.id)
        assertEquals("Hello", stored.content)
    }

    @Test
    fun readsBackEverythingItWasGiven() = runBlocking {
        val repository = repository()
        repository.insert(
            ChatMessage(
                role = MessageRole.Agent,
                type = MessageType.Text,
                timestamp = 1_000L,
                wiId = "wi-1",
                content = "How can I help?",
                status = MessageStatus.Delivered,
                header = "Support",
                footer = "Powered by Yalo",
            ),
        )

        val read = repository.messages().getOrThrow().single()

        assertEquals(
            listOf(
                MessageRole.Agent,
                MessageType.Text,
                1_000L,
                "wi-1",
                "How can I help?",
                MessageStatus.Delivered,
                "Support",
                "Powered by Yalo",
            ),
            listOf(
                read.role,
                read.type,
                read.timestamp,
                read.wiId,
                read.content,
                read.status,
                read.header,
                read.footer,
            ),
        )
    }

    @Test
    fun readsBackTheAnswersAMessageOffered() = runBlocking {
        val repository = repository()
        repository.insert(
            agentMessage("Anything else?", wiId = "wi-1").copy(
                buttons = listOf(
                    MessageButton(text = "Yes"),
                    MessageButton(
                        text = "Open the store",
                        type = MessageButtonType.Link,
                        url = "https://yalo.com",
                    ),
                ),
            ),
        )

        val read = repository.messages().getOrThrow().single()

        assertEquals(
            listOf("Yes", "Open the store"),
            read.buttons.map { button -> button.text },
        )
        assertEquals(
            listOf(MessageButtonType.Reply, MessageButtonType.Link),
            read.buttons.map { button -> button.type },
        )
        assertEquals("https://yalo.com", read.buttons.last().url)
    }

    @Test
    fun readsBackAMessageWithNoButtonsAsOfferingNone() = runBlocking {
        val repository = repository()
        repository.insert(userMessage("Hello"))

        assertEquals(
            emptyList<MessageButton>(),
            repository.messages().getOrThrow().single().buttons,
        )
    }

    @Test
    fun leavesOutWhatTheMessageNeverHad() = runBlocking {
        val read = repository().insert(userMessage("Hi")).let { repository().messages().getOrThrow().single() }

        assertNull(read.wiId)
        assertNull(read.header)
        assertNull(read.footer)
    }

    @Test
    fun showsTheLastStoredMessageFirst() = runBlocking {
        val repository = repository()
        repository.insert(userMessage("First", timestamp = 2_400L))
        // The server rounds down to the second, so a reply can carry an earlier time.
        repository.insert(userMessage("Second", timestamp = 2_000L))
        repository.insert(userMessage("Third", timestamp = 3_000L))

        val read = repository.messages().getOrThrow()

        assertEquals(listOf("Third", "Second", "First"), read.map { it.content })
    }

    @Test
    fun readsNoMoreThanItWasAskedFor() = runBlocking {
        val repository = repository()
        repository.insert(userMessage("First", timestamp = 1_000L))
        repository.insert(userMessage("Second", timestamp = 2_000L))

        val read = repository.messages(limit = 1).getOrThrow()

        assertEquals(listOf("Second"), read.map { it.content })
    }

    @Test
    fun storesAMessageFromTheBackendOnlyOnce() = runBlocking {
        val repository = repository()
        val first = repository.insert(agentMessage("Hello", wiId = "wi-1")).getOrThrow()

        val second = repository.insert(agentMessage("Hello", wiId = "wi-1")).getOrThrow()

        assertEquals(first.id, second.id)
        assertEquals(1, repository.messages().getOrThrow().size)
    }

    @Test
    fun storesEveryMessageTheUserWritesEvenWhenTheyReadTheSame() = runBlocking {
        val repository = repository()
        repository.insert(userMessage("Hello"))
        repository.insert(userMessage("Hello"))

        assertEquals(2, repository.messages().getOrThrow().size)
    }

    @Test
    fun keepsTheSameBackendIdApartAcrossConversations() = runBlocking {
        val support = repository("support-session")
        val sales = repository("sales-session")

        support.insert(agentMessage("Support says hi", wiId = "wi-1"))
        sales.insert(agentMessage("Sales says hi", wiId = "wi-1"))

        assertEquals(listOf("Support says hi"), support.messages().getOrThrow().map { it.content })
        assertEquals(listOf("Sales says hi"), sales.messages().getOrThrow().map { it.content })
    }

    @Test
    fun forgetsEveryConversationWhenAskedToDeleteAll() = runBlocking {
        val support = repository("support-session")
        val sales = repository("sales-session")
        support.insert(userMessage("Support draft"))
        sales.insert(userMessage("Sales draft"))

        val forgotten = support.deleteAll()

        assertTrue(forgotten.isSuccess)
        assertEquals(emptyList<String>(), support.messages().getOrThrow().map { it.content })
        assertEquals(emptyList<String>(), sales.messages().getOrThrow().map { it.content })
    }

    @Test
    fun forgetsSeveralConversationsAtOnceAndLeavesTheRestAlone() = runBlocking {
        val support = repository("support-session")
        val sales = repository("sales-session")
        val billing = repository("billing-session")
        support.insert(userMessage("Support draft"))
        sales.insert(userMessage("Sales draft"))
        billing.insert(userMessage("Billing draft"))

        val forgotten = support.deleteSessions(listOf("support-session", "sales-session"))

        assertTrue(forgotten.isSuccess)
        assertEquals(emptyList<String>(), support.messages().getOrThrow().map { it.content })
        assertEquals(emptyList<String>(), sales.messages().getOrThrow().map { it.content })
        assertEquals(listOf("Billing draft"), billing.messages().getOrThrow().map { it.content })
    }

    @Test
    fun forgetsAConversationItIsNotTheOneFor() = runBlocking {
        val support = repository("support-session")
        val sales = repository("sales-session")
        sales.insert(userMessage("Sales draft"))

        support.deleteSessions(listOf("sales-session"))

        assertEquals(emptyList<String>(), sales.messages().getOrThrow().map { it.content })
    }

    @Test
    fun takesConversationsItHasNothingStoredFor() = runBlocking {
        val repository = repository()
        repository.insert(userMessage("Draft"))

        assertTrue(repository.deleteSessions(emptyList()).isSuccess)
        assertTrue(repository.deleteSessions(listOf("never-heard-of-it")).isSuccess)
        assertEquals(listOf("Draft"), repository.messages().getOrThrow().map { it.content })
    }

    @Test
    fun forgetsMoreConversationsThanOneStatementCanHold() = runBlocking {
        val sessionIds: List<String> = (1..1_000).map { number -> "session-$number" }
        for (sessionId in sessionIds) {
            repository(sessionId).insert(userMessage("Draft in $sessionId"))
        }

        val forgotten = repository().deleteSessions(sessionIds)

        assertTrue(forgotten.isSuccess)
        assertEquals(emptyList<String>(), repository("session-1").messages().getOrThrow())
        assertEquals(emptyList<String>(), repository("session-1000").messages().getOrThrow())
    }

    @Test
    fun readsBackATypeItDoesNotKnowAsUnknown() = runBlocking {
        val repository = repository()
        repository.insert(
            userMessage("Hi").copy(type = MessageType.Promotion),
        )

        assertEquals(MessageType.Promotion, repository.messages().getOrThrow().single().type)
    }

    @Test
    fun readsBackTheRecordingAVoiceMessageCarries() = runBlocking {
        val repository = repository()
        val note = VoiceNote(
            durationMillis = 4_200,
            amplitudes = listOf(0.1f, 0.9f),
            mediaUrl = "media-1",
            mediaType = "audio/mp4",
            fileName = "voice-1.m4a",
            byteCount = 2_048,
            localPath = "/files/voice-1.m4a",
        )
        repository.insert(
            ChatMessage(
                role = MessageRole.User,
                type = MessageType.Voice,
                timestamp = 1_000L,
                voice = note,
            ),
        )

        assertEquals(note, repository.messages().getOrThrow().single().voice)
    }

    @Test
    fun leavesTheRecordingOffAMessageThatIsNotAVoiceMessage() = runBlocking {
        val repository = repository()
        repository.insert(userMessage("Hello"))

        assertNull(repository.messages().getOrThrow().single().voice)
    }

    @Test
    fun readsBackThePictureAnImageMessageCarries() = runBlocking {
        val repository = repository()
        val picture = ImageAttachment(
            mediaUrl = "media-1",
            mediaType = "image/jpeg",
            fileName = "holiday.jpg",
            byteCount = 4_096,
            localPath = "/files/image-1.jpg",
        )
        repository.insert(
            ChatMessage(
                role = MessageRole.User,
                type = MessageType.Image,
                timestamp = 1_000L,
                content = "Look at this",
                image = picture,
            ),
        )

        val read = repository.messages().getOrThrow().single()
        assertEquals(picture, read.image)
        assertEquals("Look at this", read.content)
    }

    @Test
    fun leavesThePictureOffAMessageThatIsNotAnImageMessage() = runBlocking {
        val repository = repository()
        repository.insert(userMessage("Hello"))

        assertNull(repository.messages().getOrThrow().single().image)
    }

    @Test
    fun readsBackTheVideoAVideoMessageCarries() = runBlocking {
        val repository = repository()
        val video = VideoAttachment(
            mediaUrl = "https://yalo.com/setup.mp4",
            mediaType = "video/mp4",
            fileName = "setup.mp4",
            byteCount = 1_048_576,
            durationMillis = 42_500,
        )
        repository.insert(
            ChatMessage(
                role = MessageRole.Agent,
                type = MessageType.Video,
                timestamp = 1_000L,
                wiId = "wi-1",
                content = "How to set it up",
                video = video,
            ),
        )

        val read = repository.messages().getOrThrow().single()
        assertEquals(video, read.video)
        assertEquals(MessageType.Video, read.type)
    }

    @Test
    fun leavesTheVideoOffAMessageThatIsNotAVideoMessage() = runBlocking {
        val repository = repository()
        repository.insert(userMessage("Hello"))

        assertNull(repository.messages().getOrThrow().single().video)
    }

    @Test
    fun readsBackTheRatingAMessageWasGiven() = runBlocking {
        val repository = repository()
        val stored = repository.insert(agentMessage("How can I help?", wiId = "wi-1")).getOrThrow()

        repository.updateFeedback(stored.id!!, FeedbackRating.ThumbsDown).getOrThrow()

        assertEquals(FeedbackRating.ThumbsDown, repository.messages().getOrThrow().single().feedback)
    }

    @Test
    fun forgetsARatingThatWasTakenBack() = runBlocking {
        val repository = repository()
        val stored = repository.insert(agentMessage("How can I help?", wiId = "wi-1")).getOrThrow()
        repository.updateFeedback(stored.id!!, FeedbackRating.ThumbsUp).getOrThrow()

        repository.updateFeedback(stored.id!!, null).getOrThrow()

        assertNull(repository.messages().getOrThrow().single().feedback)
    }

    @Test
    fun leavesTheRatingsOfAnotherConversationAlone() = runBlocking {
        val other = repository(sessionId = "other-session")
        val stored = other.insert(agentMessage("How can I help?", wiId = "wi-1")).getOrThrow()

        repository().updateFeedback(stored.id!!, FeedbackRating.ThumbsUp).getOrThrow()

        assertNull(other.messages().getOrThrow().single().feedback)
    }

    @Test
    fun reportsARatingStorageCouldNotKeep() = runBlocking {
        val repository = repository()
        database.writableDatabase.execSQL("DROP TABLE ${ChatMessageDatabaseDataSource.MESSAGE_TABLE}")

        assertTrue(repository.updateFeedback(1L, FeedbackRating.ThumbsUp).isFailure)
    }

    @Test
    fun readsBackTheButtonsAMessageWasGivenLater() = runBlocking {
        val repository = repository()
        val stored = repository.insert(agentMessage("Pick one", wiId = "wi-1")).getOrThrow()
        val buttons = listOf(MessageButton(text = "Track order", type = MessageButtonType.Postback, selected = true))

        repository.updateButtons(stored.id!!, buttons).getOrThrow()

        assertEquals(buttons, repository.messages().getOrThrow().single().buttons)
    }

    @Test
    fun readsBackTheCardsACarouselCarries() = runBlocking {
        val repository = repository()
        val cards = listOf(
            CarouselItem(
                title = "Cola",
                media = CarouselMedia(CarouselMediaType.Image, "https://cdn.example.com/cola.jpg", 800, 600),
                buttons = listOf(MessageButton(text = "Add to cart", type = MessageButtonType.Postback)),
            ),
        )
        repository.insert(agentMessage("Our best sellers", wiId = "wi-1").copy(type = MessageType.Carousel, carousel = cards))

        assertEquals(cards, repository.messages().getOrThrow().single().carousel)
    }

    @Test
    fun readsBackTheCardsACarouselWasGivenLater() = runBlocking {
        val repository = repository()
        val stored = repository.insert(agentMessage("Our best sellers", wiId = "wi-1")).getOrThrow()
        val cards = listOf(
            CarouselItem(title = "Cola", buttons = listOf(MessageButton(text = "Add to cart", selected = true))),
        )

        repository.updateCarousel(stored.id!!, cards).getOrThrow()

        assertEquals(cards, repository.messages().getOrThrow().single().carousel)
    }

    @Test
    fun reportsButtonsStorageCouldNotKeep() = runBlocking {
        val repository = repository()
        database.writableDatabase.execSQL("DROP TABLE ${ChatMessageDatabaseDataSource.MESSAGE_TABLE}")

        assertTrue(repository.updateButtons(1L, emptyList()).isFailure)
    }

    @Test
    fun reportsStorageBreakingInsteadOfThrowing() = runBlocking {
        val repository = repository()
        database.writableDatabase.execSQL("DROP TABLE ${ChatMessageDatabaseDataSource.MESSAGE_TABLE}")

        val inserted = repository.insert(userMessage("Hello"))
        val read = repository.messages()

        assertTrue(inserted.isFailure)
        assertTrue(read.isFailure)
    }

    private fun repository(sessionId: String = "session-id") = ChatMessageRepositoryLocal(
        database = database,
        sessionId = sessionId,
        dispatcher = Dispatchers.Unconfined,
    )

    private fun userMessage(content: String, timestamp: Long = 1_000L) = ChatMessage(
        role = MessageRole.User,
        type = MessageType.Text,
        timestamp = timestamp,
        content = content,
    )

    private fun agentMessage(content: String, wiId: String) = ChatMessage(
        role = MessageRole.Agent,
        type = MessageType.Text,
        timestamp = 1_000L,
        wiId = wiId,
        content = content,
    )
}
