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
import ai.yalo.chat.sdk.ui.messages.ChatMessageItem
import ai.yalo.chat.sdk.ui.videos.CHAT_VIDEO_PLAYER_TAG
import ai.yalo.chat.sdk.ui.videos.VideoPreview
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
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
            CarouselMessageBody(message = carousel(), loadMedia = { null }, onButtonClick = { _, _ -> })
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

        composeRule.onNodeWithTag(CHAT_CAROUSEL_CARDS_TAG).performScrollToIndex(2)

        composeRule.onNodeWithText("Water").assertIsDisplayed()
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
    fun showsOnlyTheLinesOfACarouselWithNoCards() {
        composeRule.setContent {
            CarouselMessageBody(
                message = carousel().copy(carousel = emptyList()),
                loadMedia = { null },
                onButtonClick = { _, _ -> },
            )
        }

        composeRule.onNodeWithText("Our best sellers").assertIsDisplayed()
        composeRule.onAllNodesWithTag(CHAT_CAROUSEL_CARD_TAG).assertCountEquals(0)
    }

    @Test
    fun leavesOutLinesTheChannelDidNotSend() {
        composeRule.setContent {
            CarouselMessageBody(
                message = carousel().copy(header = null, footer = " ", content = ""),
                loadMedia = { null },
                onButtonClick = { _, _ -> },
            )
        }

        composeRule.onNodeWithTag(CHAT_CAROUSEL_HEADER_TAG).assertDoesNotExist()
        composeRule.onNodeWithTag(CHAT_CAROUSEL_FOOTER_TAG).assertDoesNotExist()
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
            card("Water", null),
        ),
    )

    private fun card(title: String, media: CarouselMedia?): CarouselItem = CarouselItem(
        title = title,
        media = media,
        buttons = listOf(MessageButton(text = "Add to cart", type = MessageButtonType.Postback)),
    )
}
