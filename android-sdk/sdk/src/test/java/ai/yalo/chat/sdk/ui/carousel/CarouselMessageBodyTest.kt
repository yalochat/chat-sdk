// Copyright (c) Yalochat, Inc. All rights reserved.
package ai.yalo.chat.sdk.ui.carousel

import ai.yalo.chat.sdk.domain.models.CarouselItem
import ai.yalo.chat.sdk.domain.models.CarouselMedia
import ai.yalo.chat.sdk.domain.models.CarouselMediaType
import ai.yalo.chat.sdk.domain.models.ChatMessage
import ai.yalo.chat.sdk.domain.models.MessageButton
import ai.yalo.chat.sdk.domain.models.MessageButtonType
import ai.yalo.chat.sdk.domain.models.MessageRole
import ai.yalo.chat.sdk.domain.models.MessageType
import ai.yalo.chat.sdk.ui.messages.CHAT_AGENT_MESSAGE_TAG
import ai.yalo.chat.sdk.ui.messages.CHAT_MESSAGE_TIMESTAMP_TAG
import ai.yalo.chat.sdk.ui.messages.CHAT_UNSUPPORTED_MESSAGE_TAG
import ai.yalo.chat.sdk.ui.messages.ChatMessageItem
import ai.yalo.chat.sdk.ui.videos.CHAT_VIDEO_PLAYER_TAG
import ai.yalo.chat.sdk.ui.videos.VideoPreview
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CarouselMessageBodyTest {

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun showsTheLinesAroundTheCards() {
        composeRule.setContent {
            ChatMessageItem(message = carousel())
        }

        composeRule.onNodeWithText("Our best sellers").assertIsDisplayed()
        composeRule.onNodeWithText("Swipe to see more").assertIsDisplayed()
        composeRule.onNodeWithText("Prices include VAT").assertIsDisplayed()
        composeRule.onNodeWithText("Cola").assertIsDisplayed()
    }

    @Test
    fun scrollsSidewaysToTheCardsThatDoNotFit() {
        composeRule.setContent {
            CarouselMessageBody(message = carousel(), loadMedia = { null }, onButtonClick = { _, _ -> })
        }

        composeRule.onNodeWithText("Water").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun saysWhichCardATappedButtonIsOn() {
        val tapped = mutableListOf<Pair<Int, String>>()
        composeRule.setContent {
            CarouselMessageBody(
                message = carousel(),
                loadMedia = { null },
                onButtonClick = { index, button -> tapped.add(index to button.text) },
            )
        }

        composeRule.onAllNodesWithText("Add to cart")[1].performClick()

        assertEquals(listOf(1 to "Add to cart"), tapped)
    }

    @Test
    fun holdsRoomForMediaThatIsStillOnItsWay() {
        val arriving = CompletableDeferred<CarouselMediaPreview?>()
        composeRule.setContent {
            CarouselMessageBody(message = carousel(), loadMedia = { arriving.await() }, onButtonClick = { _, _ -> })
        }

        composeRule.onAllNodesWithTag(CHAT_CAROUSEL_MEDIA_LOADING_TAG).onFirst().assertIsDisplayed()
    }

    @Test
    fun showsThePictureOfACard() {
        val picture = Bitmap.createBitmap(80, 60, Bitmap.Config.ARGB_8888).asImageBitmap()
        composeRule.setContent {
            CarouselMessageBody(
                message = carousel(),
                loadMedia = { CarouselMediaPreview.Image(picture) },
                onButtonClick = { _, _ -> },
            )
        }

        composeRule.onAllNodesWithTag(CHAT_CAROUSEL_MEDIA_TAG).onFirst().assertIsDisplayed()
    }

    @Test
    fun playsTheVideoOfACardWhenItIsTapped() {
        val preview = VideoPreview(
            file = folder.newFile("promo.mp4"),
            poster = Bitmap.createBitmap(80, 60, Bitmap.Config.ARGB_8888).asImageBitmap(),
            durationMillis = 15_000,
        )
        composeRule.setContent {
            CarouselMessageBody(
                message = carousel(),
                loadMedia = { CarouselMediaPreview.Video(preview) },
                onButtonClick = { _, _ -> },
            )
        }

        composeRule.onAllNodesWithContentDescription("Play video").onFirst().performClick()

        composeRule.onNodeWithTag(CHAT_VIDEO_PLAYER_TAG).assertExists()
    }

    @Test
    fun keepsTheCardWhenItsMediaCannotBeRead() {
        composeRule.setContent {
            CarouselMessageBody(message = carousel(), loadMedia = { null }, onButtonClick = { _, _ -> })
        }

        composeRule.onAllNodesWithTag(CHAT_CAROUSEL_MEDIA_LOADING_TAG).assertCountEquals(0)
        composeRule.onNodeWithText("Cola").assertIsDisplayed()
    }

    @Test
    fun showsAnImagePlaceholderWhenTheMediaCannotBeRead() {
        val message = carousel()
        composeRule.setContent {
            CarouselMessageBody(message = message, loadMedia = { null }, onButtonClick = { _, _ -> })
        }

        composeRule.onAllNodesWithTag(CHAT_CAROUSEL_MEDIA_MISSING_TAG).assertCountEquals(message.carousel.size)
    }

    @Test
    fun makesEveryCardAsTallAsTheTallestOne() {
        val message = carousel().let { message ->
            message.copy(
                carousel = message.carousel.mapIndexed { index, item ->
                    item.copy(buttons = List(index + 1) { MessageButton(text = "Option $it") })
                },
            )
        }
        composeRule.setContent {
            CarouselMessageBody(message = message, loadMedia = { null }, onButtonClick = { _, _ -> })
        }

        val heights = composeRule.onAllNodesWithTag(CHAT_CAROUSEL_CARD_TAG)
            .fetchSemanticsNodes()
            .map { node -> node.size.height }
        assertEquals(3, heights.size)
        assertEquals(1, heights.distinct().size)
    }

    @Test
    fun showsACarouselWithACardWithoutMediaAsUnsupported() {
        val message = carousel().let { message ->
            message.copy(carousel = message.carousel + card("Juice", null))
        }
        composeRule.setContent {
            ChatMessageItem(message = message)
        }

        composeRule.onNodeWithTag(CHAT_UNSUPPORTED_MESSAGE_TAG).assertIsDisplayed()
        composeRule.onAllNodesWithTag(CHAT_CAROUSEL_CARD_TAG).assertCountEquals(0)
    }

    @Test
    fun showsACarouselWithNoCardsAsUnsupported() {
        composeRule.setContent {
            ChatMessageItem(message = carousel().copy(carousel = emptyList()))
        }

        composeRule.onNodeWithTag(CHAT_UNSUPPORTED_MESSAGE_TAG).assertIsDisplayed()
        composeRule.onAllNodesWithTag(CHAT_CAROUSEL_CARD_TAG).assertCountEquals(0)
    }

    @Test
    fun cutsALongTitleTo160Characters() {
        val message = carousel().withFirstCard { item -> item.copy(title = "t".repeat(200)) }
        composeRule.setContent {
            CarouselMessageBody(message = message, loadMedia = { null }, onButtonClick = { _, _ -> })
        }

        composeRule.onNodeWithText("t".repeat(159) + "\u2026").assertExists()
    }

    @Test
    fun drawsATitleOnAtMostThreeLines() {
        val message = carousel().withFirstCard { item -> item.copy(title = "one\ntwo\nthree\nfour\nfive") }
        composeRule.setContent {
            CarouselMessageBody(message = message, loadMedia = { null }, onButtonClick = { _, _ -> })
        }

        val layouts = mutableListOf<TextLayoutResult>()
        composeRule.onNodeWithText("one", substring = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action -> action(layouts) }
        assertEquals(3, layouts.single().lineCount)
    }

    @Test
    fun cutsALongButtonLabelTo20CharactersButSendsItWhole() {
        val label = "Add this product to my cart"
        var tapped: MessageButton? = null
        val message = carousel().withFirstCard { item ->
            item.copy(buttons = listOf(MessageButton(text = label, type = MessageButtonType.Postback)))
        }
        composeRule.setContent {
            CarouselMessageBody(message = message, loadMedia = { null }, onButtonClick = { _, button -> tapped = button })
        }

        composeRule.onNodeWithText(label.take(19) + "\u2026").performClick()

        assertEquals(label, tapped?.text)
    }

    @Test
    fun showsAtMostTwoButtonsOnACard() {
        val message = carousel().withFirstCard { item ->
            item.copy(buttons = listOf("One", "Two", "Three").map { text -> MessageButton(text = text) })
        }
        composeRule.setContent {
            CarouselMessageBody(message = message, loadMedia = { null }, onButtonClick = { _, _ -> })
        }

        composeRule.onNodeWithText("Two").assertExists()
        composeRule.onNodeWithText("Three").assertDoesNotExist()
    }

    @Test
    fun cutsALongBodyTo1024Characters() {
        val message = carousel().copy(content = "b".repeat(1_100))
        composeRule.setContent {
            ChatMessageItem(message = message)
        }

        composeRule.onNodeWithText("b".repeat(1_023) + "\u2026").assertExists()
    }

    @Test
    fun drawsACarouselWithASingleCard() {
        val message = carousel().let { message -> message.copy(carousel = message.carousel.take(1)) }
        composeRule.setContent {
            ChatMessageItem(message = message)
        }

        composeRule.onAllNodesWithTag(CHAT_CAROUSEL_CARD_TAG).assertCountEquals(1)
        composeRule.onNodeWithTag(CHAT_UNSUPPORTED_MESSAGE_TAG).assertDoesNotExist()
    }

    @Test
    fun leavesOutLinesTheChannelDidNotSend() {
        composeRule.setContent {
            ChatMessageItem(message = carousel().copy(header = null, footer = " ", content = ""))
        }

        composeRule.onNodeWithTag(CHAT_CAROUSEL_HEADER_TAG).assertDoesNotExist()
        composeRule.onNodeWithTag(CHAT_CAROUSEL_FOOTER_TAG).assertDoesNotExist()
    }

    @Test
    fun putsTheHeaderAndBodyInTheBubbleAndTheCardsBelowIt() {
        composeRule.setContent {
            ChatMessageItem(message = carousel())
        }

        val inBubble = hasAnyAncestor(hasTestTag(CHAT_AGENT_MESSAGE_TAG))
        composeRule.onNode(hasText("Our best sellers") and inBubble).assertExists()
        composeRule.onNode(hasText("Swipe to see more") and inBubble).assertExists()
        composeRule.onNode(hasTestTag(CHAT_CAROUSEL_CARDS_TAG) and inBubble).assertDoesNotExist()
        composeRule.onNode(hasTestTag(CHAT_CAROUSEL_FOOTER_TAG) and inBubble).assertDoesNotExist()
        val bubble = composeRule.onNodeWithTag(CHAT_AGENT_MESSAGE_TAG).getUnclippedBoundsInRoot()
        val cards = composeRule.onNodeWithTag(CHAT_CAROUSEL_CARDS_TAG).getUnclippedBoundsInRoot()
        val footer = composeRule.onNodeWithTag(CHAT_CAROUSEL_FOOTER_TAG).getUnclippedBoundsInRoot()
        assertTrue(cards.top >= bubble.bottom)
        assertTrue(footer.top >= cards.bottom)
    }

    @Test
    fun drawsNoBubbleWhenTheCarouselHasNoHeaderOrBody() {
        composeRule.setContent {
            ChatMessageItem(message = carousel().copy(header = null, content = ""), showTimestamp = true)
        }

        composeRule.onNodeWithTag(CHAT_AGENT_MESSAGE_TAG).assertDoesNotExist()
        composeRule.onNodeWithTag(CHAT_CAROUSEL_CARDS_TAG).assertExists()
        val footer = composeRule.onNodeWithTag(CHAT_CAROUSEL_FOOTER_TAG).getUnclippedBoundsInRoot()
        val timestamp = composeRule.onNodeWithTag(CHAT_MESSAGE_TIMESTAMP_TAG).getUnclippedBoundsInRoot()
        assertTrue(timestamp.top >= footer.bottom)
    }

    @Test
    fun putsTheTimestampInTheBubbleWhenThereIsOne() {
        composeRule.setContent {
            ChatMessageItem(message = carousel(), showTimestamp = true)
        }

        composeRule.onNode(
            hasTestTag(CHAT_MESSAGE_TIMESTAMP_TAG) and hasAnyAncestor(hasTestTag(CHAT_AGENT_MESSAGE_TAG)),
        ).assertExists()
    }

    @Test
    fun drawsACarouselTheAgentSentInTheConversation() {
        var tapped: Pair<Int, MessageButton>? = null
        composeRule.setContent {
            ChatMessageItem(
                message = carousel(),
                showTimestamp = true,
                onCarouselButton = { _, index, button -> tapped = index to button },
            )
        }

        composeRule.onNodeWithTag(CHAT_AGENT_MESSAGE_TAG).assertIsDisplayed()
        composeRule.onAllNodesWithText("Add to cart").onFirst().performClick()
        assertEquals(0, tapped?.first)
    }

    private fun carousel(): ChatMessage = ChatMessage(
        role = MessageRole.Agent,
        type = MessageType.Carousel,
        timestamp = 1_000L,
        id = 1L,
        header = "Our best sellers",
        content = "Swipe to see more",
        footer = "Prices include VAT",
        carousel = listOf(
            card("Cola", CarouselMedia(CarouselMediaType.Video, "https://cdn.example.com/cola.mp4", 800, 600)),
            card("Orange", CarouselMedia(CarouselMediaType.Image, "https://cdn.example.com/orange.jpg")),
            card("Water", CarouselMedia(CarouselMediaType.Image, "https://cdn.example.com/water.jpg")),
        ),
    )

    private fun card(title: String, media: CarouselMedia?): CarouselItem = CarouselItem(
        title = title,
        media = media,
        buttons = listOf(MessageButton(text = "Add to cart", type = MessageButtonType.Postback)),
    )

    private fun ChatMessage.withFirstCard(change: (CarouselItem) -> CarouselItem): ChatMessage =
        copy(carousel = listOf(change(carousel.first())) + carousel.drop(1))
}
