// Copyright (c) Yalochat, Inc. All rights reserved.
package ai.yalo.chat.sdk.ui.messages

import androidx.compose.ui.test.isNotSelected
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import ai.yalo.chat.sdk.MessageButtonsPosition
import ai.yalo.chat.sdk.ui.theme.ChatTheme
import ai.yalo.chat.sdk.ui.theme.ProvideChatTheme
import ai.yalo.chat.sdk.YaloChatMessageAvatar
import ai.yalo.chat.sdk.domain.models.ChatMessage
import ai.yalo.chat.sdk.domain.models.FeedbackRating
import ai.yalo.chat.sdk.domain.models.MessageButton
import ai.yalo.chat.sdk.domain.models.MessageButtonType
import ai.yalo.chat.sdk.domain.models.MessageRole
import ai.yalo.chat.sdk.domain.models.MessageType
import ai.yalo.chat.sdk.domain.models.VoiceNote
import ai.yalo.chat.sdk.ui.voice.CHAT_VOICE_MESSAGE_TAG
import ai.yalo.chat.sdk.ui.voice.CHAT_VOICE_PLAY_BUTTON_TAG
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import android.graphics.Bitmap
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ChatMessageItemTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun showsWhatTheUserWrote() {
        composeRule.setContent {
            ChatMessageItem(message(role = MessageRole.User, content = "Hello"))
        }

        composeRule.onNodeWithText("Hello").assertIsDisplayed()
        composeRule.onNodeWithTag(CHAT_USER_MESSAGE_TAG).assertIsDisplayed()
        composeRule.onNodeWithTag(CHAT_AGENT_MESSAGE_TAG).assertDoesNotExist()
    }

    @Test
    fun showsWhatTheAgentAnswered() {
        composeRule.setContent {
            ChatMessageItem(message(role = MessageRole.Agent, content = "How can I help?"))
        }

        composeRule.onNodeWithText("How can I help?").assertIsDisplayed()
        composeRule.onNodeWithTag(CHAT_AGENT_MESSAGE_TAG).assertIsDisplayed()
        composeRule.onNodeWithTag(CHAT_USER_MESSAGE_TAG).assertDoesNotExist()
    }

    @Test
    fun readsWhatTheAgentAnsweredAsMarkdown() {
        composeRule.setContent {
            ChatMessageItem(message(role = MessageRole.Agent, content = "**Shipped** today"))
        }

        composeRule.onNodeWithText("Shipped today").assertIsDisplayed()
    }

    @Test
    fun showsWhatThePersonTypedTheWayTheyTypedIt() {
        composeRule.setContent {
            ChatMessageItem(message(role = MessageRole.User, content = "**Shipped** today"))
        }

        composeRule.onNodeWithText("**Shipped** today").assertIsDisplayed()
    }

    @Test
    fun saysSoRatherThanDroppingAMessageItCannotDraw() {
        composeRule.setContent {
            ChatMessageItem(
                message(role = MessageRole.Agent, content = "").copy(type = MessageType.Voice),
            )
        }

        composeRule.onNodeWithTag(CHAT_UNSUPPORTED_MESSAGE_TAG).assertIsDisplayed()
    }

    @Test
    fun keepsTheUnsupportedNoticeForEveryKindItCannotDraw() {
        val undrawable = MessageType.entries - MessageType.Text - MessageType.Carousel
        composeRule.setContent {
            Column {
                MessageRole.entries.forEach { role ->
                    undrawable.forEach { type ->
                        ChatMessageItem(message(role = role, content = "raw").copy(type = type))
                    }
                }
            }
        }

        composeRule.onAllNodesWithTag(CHAT_UNSUPPORTED_MESSAGE_TAG)
            .assertCountEquals(undrawable.size * MessageRole.entries.size)
        composeRule.onAllNodesWithText("raw").assertCountEquals(0)
    }

    @Test
    fun offersTheAnswersItWasGiven() {
        composeRule.setContent {
            ChatMessageItem(
                message = message(role = MessageRole.Agent, content = "Anything else?"),
                quickReplies = listOf(MessageButton(text = "Yes"), MessageButton(text = "No")),
            )
        }

        composeRule.onNodeWithText("Yes").assertIsDisplayed()
        composeRule.onNodeWithText("No").assertIsDisplayed()
        composeRule.onAllNodesWithTag(CHAT_QUICK_REPLY_TAG).assertCountEquals(2)
    }

    @Test
    fun offersNothingWhenItWasGivenNoAnswers() {
        composeRule.setContent {
            ChatMessageItem(message(role = MessageRole.Agent, content = "Anything else?"))
        }

        composeRule.onNodeWithTag(CHAT_QUICK_REPLY_TAG).assertDoesNotExist()
    }

    @Test
    fun saysTheAnswerThatWasTapped() {
        val chosen = mutableListOf<String>()
        composeRule.setContent {
            ChatMessageItem(
                message = message(role = MessageRole.Agent, content = "Anything else?"),
                quickReplies = listOf(MessageButton(text = "Yes"), MessageButton(text = "No")),
                onQuickReply = { text -> chosen.add(text) },
            )
        }

        composeRule.onNodeWithText("No").performClick()

        assertEquals(listOf("No"), chosen)
    }

    @Test
    fun showsTheButtonsTheMessageKeeps() {
        composeRule.setContent {
            ChatMessageItem(message = messageWithButtons("Pick one", "Track order", "Talk to us"))
        }

        composeRule.onNodeWithText("Track order").assertIsDisplayed()
        composeRule.onNodeWithText("Talk to us").assertIsDisplayed()
        composeRule.onAllNodesWithTag(CHAT_MESSAGE_BUTTON_TAG).assertCountEquals(2)
    }

    @Test
    fun keepsTheButtonsWhateverTheConversationIsOfferingNow() {
        composeRule.setContent {
            ChatMessageItem(
                message = messageWithButtons("Pick one", "Track order"),
                quickReplies = emptyList(),
            )
        }

        composeRule.onNodeWithTag(CHAT_MESSAGE_BUTTON_TAG).assertIsDisplayed()
    }

    @Test
    fun drawsNoButtonsOnAMessageThatCarriesNone() {
        composeRule.setContent {
            ChatMessageItem(message(role = MessageRole.Agent, content = "Anything else?"))
        }

        composeRule.onNodeWithTag(CHAT_MESSAGE_BUTTON_TAG).assertDoesNotExist()
    }

    @Test
    fun leavesTheAnswersOutOfTheButtonsItKeeps() {
        composeRule.setContent {
            ChatMessageItem(
                message = message(role = MessageRole.Agent, content = "Pick one").copy(
                    buttons = listOf(
                        MessageButton(text = "Yes"),
                        MessageButton(text = "Track order", type = MessageButtonType.Postback),
                    ),
                ),
            )
        }

        composeRule.onAllNodesWithTag(CHAT_MESSAGE_BUTTON_TAG).assertCountEquals(1)
        composeRule.onNodeWithText("Track order").assertIsDisplayed()
    }

    @Test
    fun opensTheAddressOfALinkThatWasTapped() {
        val opened = mutableListOf<String>()
        val tapped = mutableListOf<String>()
        composeRule.setContent {
            CompositionLocalProvider(LocalUriHandler provides uriHandler { uri -> opened.add(uri) }) {
                ChatMessageItem(
                    message = messageWithLink("Open the store", url = "https://example.com/store"),
                    onPostback = { _, button -> tapped.add(button.text) },
                )
            }
        }

        composeRule.onNodeWithText("Open the store").performClick()

        assertEquals(listOf("https://example.com/store"), opened)
        assertEquals(emptyList<String>(), tapped)
    }

    @Test
    fun marksALinkWithAnArrow() {
        composeRule.setContent {
            ChatMessageItem(message = messageWithLink("Open the store", url = "https://example.com/store"))
        }

        composeRule.onNodeWithTag(CHAT_MESSAGE_BUTTON_TAG).assertIsDisplayed()
        composeRule.onNodeWithTag(CHAT_LINK_ICON_TAG, useUnmergedTree = true).assertExists()
    }

    @Test
    fun leavesTheArrowOffAButtonThatIsNotALink() {
        composeRule.setContent {
            ChatMessageItem(message = messageWithButtons("Pick one", "Track order"))
        }

        composeRule.onNodeWithTag(CHAT_LINK_ICON_TAG, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun saysTheTextOfALinkWithNoAddress() {
        val tapped = mutableListOf<String>()
        composeRule.setContent {
            ChatMessageItem(
                message = messageWithLink("Open the store", url = null),
                onPostback = { _, button -> tapped.add(button.text) },
            )
        }

        composeRule.onNodeWithText("Open the store").performClick()

        assertEquals(listOf("Open the store"), tapped)
    }

    @Test
    fun staysOpenWhenNothingCanOpenALink() {
        composeRule.setContent {
            CompositionLocalProvider(
                LocalUriHandler provides uriHandler { throw IllegalArgumentException("no browser") },
            ) {
                ChatMessageItem(message = messageWithLink("Open the store", url = "https://example.com/store"))
            }
        }

        composeRule.onNodeWithText("Open the store").performClick()

        composeRule.onNodeWithText("Open the store").assertIsDisplayed()
    }

    @Test
    fun saysTheButtonThatWasTapped() {
        val tapped = mutableListOf<String>()
        composeRule.setContent {
            ChatMessageItem(
                message = messageWithButtons("Pick one", "Track order", "Talk to us"),
                onPostback = { _, button -> tapped.add(button.text) },
            )
        }

        composeRule.onNodeWithText("Talk to us").performClick()

        assertEquals(listOf("Talk to us"), tapped)
    }

    @Test
    fun highlightsTheButtonThatWasPicked() {
        composeRule.setContent {
            ChatMessageItem(
                message = messageWithButtons("Pick one", "Track order", "Talk to us").let { message ->
                    message.copy(buttons = message.buttons.map { it.copy(selected = it.text == "Talk to us") })
                },
            )
        }

        composeRule.onNode(hasText("Talk to us") and isSelected()).assertIsDisplayed()
        composeRule.onNode(hasText("Track order") and isNotSelected()).assertIsDisplayed()
    }

    @Test
    fun saysWhichMessageTheTappedButtonBelongsTo() {
        val message = messageWithButtons("Pick one", "Track order")
        val tapped = mutableListOf<ChatMessage>()
        composeRule.setContent {
            ChatMessageItem(
                message = message,
                onPostback = { owner, _ -> tapped.add(owner) },
            )
        }

        composeRule.onNodeWithText("Track order").performClick()

        assertEquals(listOf(message), tapped)
    }

    @Test
    fun showsAVoiceNoteTheUserRecorded() {
        composeRule.setContent {
            ChatMessageItem(voiceMessage(role = MessageRole.User))
        }

        composeRule.onNodeWithTag(CHAT_VOICE_MESSAGE_TAG).assertIsDisplayed()
        composeRule.onNodeWithTag(CHAT_USER_MESSAGE_TAG).assertIsDisplayed()
    }

    @Test
    fun showsAVoiceNoteTheAgentSent() {
        composeRule.setContent {
            ChatMessageItem(voiceMessage(role = MessageRole.Agent))
        }

        composeRule.onNodeWithTag(CHAT_VOICE_MESSAGE_TAG).assertIsDisplayed()
        composeRule.onNodeWithTag(CHAT_AGENT_MESSAGE_TAG).assertIsDisplayed()
    }

    @Test
    fun saysWhichVoiceNoteWasTapped() {
        val tapped = mutableListOf<Long?>()
        composeRule.setContent {
            ChatMessageItem(
                message = voiceMessage(role = MessageRole.User),
                onVoiceMessageToggled = { message -> tapped.add(message.id) },
            )
        }

        composeRule.onNodeWithTag(CHAT_VOICE_PLAY_BUTTON_TAG).performClick()

        assertEquals(listOf<Long?>(7L), tapped)
    }

    @Test
    fun saysWhichVoiceNoteTheAgentSentWasTapped() {
        val tapped = mutableListOf<Long?>()
        composeRule.setContent {
            ChatMessageItem(
                message = voiceMessage(role = MessageRole.Agent),
                onVoiceMessageToggled = { message -> tapped.add(message.id) },
            )
        }

        composeRule.onNodeWithTag(CHAT_VOICE_PLAY_BUTTON_TAG).performClick()

        assertEquals(listOf<Long?>(7L), tapped)
    }

    @Test
    fun standsInForAKindOfMessageItCannotDrawYet() {
        composeRule.setContent {
            Column {
                ChatMessageItem(
                    message(role = MessageRole.User, content = "").copy(type = MessageType.Product),
                )
                ChatMessageItem(
                    message(role = MessageRole.Agent, content = "").copy(type = MessageType.Product),
                )
            }
        }

        composeRule.onAllNodesWithTag(CHAT_UNSUPPORTED_MESSAGE_TAG).assertCountEquals(2)
    }

    private fun voiceMessage(role: MessageRole) = ChatMessage(
        role = role,
        type = MessageType.Voice,
        timestamp = 1_000L,
        id = 7L,
        voice = VoiceNote(durationMillis = 4_000, amplitudes = listOf(0.2f, 0.9f)),
    )

    @Test
    fun offersARatingUnderAReplyFromTheChannel() {
        composeRule.setContent {
            ChatMessageItem(rateable(), onFeedback = { _, _ -> })
        }

        composeRule.onNodeWithTag(CHAT_THUMBS_UP_TAG).assertIsDisplayed().assertIsOff()
        composeRule.onNodeWithTag(CHAT_THUMBS_DOWN_TAG).assertIsDisplayed().assertIsOff()
    }

    @Test
    fun showsTheRatingThePersonPicked() {
        composeRule.setContent {
            ChatMessageItem(rateable().copy(feedback = FeedbackRating.ThumbsDown), onFeedback = { _, _ -> })
        }

        composeRule.onNodeWithTag(CHAT_THUMBS_DOWN_TAG).assertIsOn()
        composeRule.onNodeWithTag(CHAT_THUMBS_UP_TAG).assertIsOff()
    }

    @Test
    fun saysWhichThumbWasTappedOnWhichMessage() {
        val message = rateable().copy(feedback = FeedbackRating.ThumbsUp)
        val rated = mutableListOf<Pair<ChatMessage, FeedbackRating>>()
        composeRule.setContent {
            ChatMessageItem(message, onFeedback = { tapped, rating -> rated.add(tapped to rating) })
        }

        composeRule.onNodeWithTag(CHAT_THUMBS_UP_TAG).performClick()
        composeRule.onNodeWithTag(CHAT_THUMBS_DOWN_TAG).performClick()

        assertEquals(
            listOf(message to FeedbackRating.ThumbsUp, message to FeedbackRating.ThumbsDown),
            rated,
        )
    }

    @Test
    fun offersNoRatingWhenTheChatLeavesItOut() {
        composeRule.setContent {
            ChatMessageItem(rateable())
        }

        composeRule.onNodeWithTag(CHAT_THUMBS_UP_TAG).assertDoesNotExist()
    }

    @Test
    fun offersNoRatingOnWhatThePersonWrote() {
        composeRule.setContent {
            ChatMessageItem(rateable().copy(role = MessageRole.User), onFeedback = { _, _ -> })
        }

        composeRule.onNodeWithTag(CHAT_THUMBS_UP_TAG).assertDoesNotExist()
    }

    @Test
    fun offersNoRatingOnAMessageThatIsNotText() {
        composeRule.setContent {
            ChatMessageItem(rateable().copy(type = MessageType.Voice), onFeedback = { _, _ -> })
        }

        composeRule.onNodeWithTag(CHAT_THUMBS_UP_TAG).assertDoesNotExist()
    }

    @Test
    fun offersNoRatingOnAMessageTheChannelDoesNotKnow() {
        composeRule.setContent {
            ChatMessageItem(rateable().copy(wiId = null), onFeedback = { _, _ -> })
        }

        composeRule.onNodeWithTag(CHAT_THUMBS_UP_TAG).assertDoesNotExist()
    }

    private fun rateable() = message(role = MessageRole.Agent, content = "How can I help?").copy(id = 1L, wiId = "wi-1")

    @Test
    fun showsTheUserAvatarInitialsBesideTheirMessage() {
        composeRule.setContent {
            ChatMessageItem(
                message(role = MessageRole.User, content = "Hello"),
                userAvatar = YaloChatMessageAvatar.Text("JR"),
            )
        }

        composeRule.onNodeWithTag(CHAT_USER_AVATAR_TAG).assertIsDisplayed()
        composeRule.onNodeWithText("JR").assertIsDisplayed()
    }

    @Test
    fun showsAtMostTwoCharactersOfTheInitials() {
        composeRule.setContent {
            ChatMessageItem(
                message(role = MessageRole.Agent, content = "Hi"),
                assistantAvatar = YaloChatMessageAvatar.Text("ABC"),
            )
        }

        composeRule.onNodeWithText("AB").assertIsDisplayed()
    }

    @Test
    fun showsTheAvatarImage() {
        composeRule.setContent {
            ChatMessageItem(
                message(role = MessageRole.Agent, content = "Hi"),
                assistantAvatar = YaloChatMessageAvatar.Image(Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)),
            )
        }

        composeRule.onNodeWithTag(CHAT_ASSISTANT_AVATAR_TAG).assertIsDisplayed()
    }

    @Test
    fun drawsOnlyTheAvatarOfTheSenderSide() {
        composeRule.setContent {
            ChatMessageItem(
                message(role = MessageRole.Agent, content = "Hi"),
                userAvatar = YaloChatMessageAvatar.Text("JR"),
            )
        }

        composeRule.onNodeWithTag(CHAT_USER_AVATAR_TAG).assertDoesNotExist()
        composeRule.onNodeWithTag(CHAT_ASSISTANT_AVATAR_TAG).assertDoesNotExist()
    }

    @Test
    fun leavesTheAvatarOutWhenItIsNotThisMessagesTurn() {
        composeRule.setContent {
            ChatMessageItem(
                message(role = MessageRole.User, content = "Hello"),
                userAvatar = YaloChatMessageAvatar.Text("JR"),
                showsAvatar = false,
            )
        }

        composeRule.onNodeWithTag(CHAT_USER_AVATAR_TAG).assertDoesNotExist()
        composeRule.onNodeWithText("Hello").assertIsDisplayed()
    }

    @Test
    fun leavesTheAssistantAvatarOutOfTheWelcomeMessage() {
        composeRule.setContent {
            ChatMessageItem(
                message(role = MessageRole.Agent, content = "Welcome"),
                isWelcome = true,
                assistantAvatar = YaloChatMessageAvatar.Text("YA"),
            )
        }

        composeRule.onNodeWithTag(CHAT_ASSISTANT_AVATAR_TAG).assertDoesNotExist()
    }

    @Test
    fun showsWhenEachMessageWasSentWhenAsked() {
        composeRule.setContent {
            Column {
                ChatMessageItem(message(role = MessageRole.User, content = "Hi"), showTimestamp = true)
                ChatMessageItem(message(role = MessageRole.Agent, content = "Hello"), showTimestamp = true)
            }
        }

        composeRule.onNode(
            hasTestTag(CHAT_MESSAGE_TIMESTAMP_TAG) and hasAnyAncestor(hasTestTag(CHAT_USER_MESSAGE_TAG)),
        ).assertIsDisplayed()
        composeRule.onNode(
            hasTestTag(CHAT_MESSAGE_TIMESTAMP_TAG) and hasAnyAncestor(hasTestTag(CHAT_AGENT_MESSAGE_TAG)),
        ).assertIsDisplayed()
    }

    @Test
    fun leavesWhenEachMessageWasSentOutByDefault() {
        composeRule.setContent {
            ChatMessageItem(message(role = MessageRole.Agent, content = "Hello"))
        }

        composeRule.onNodeWithTag(CHAT_MESSAGE_TIMESTAMP_TAG).assertDoesNotExist()
    }

    @Test
    fun drawsTheButtonsInsideTheBubbleWhenAsked() {
        composeRule.setContent {
            ChatMessageItem(
                messageWithButtons("Pick one", "Ticket"),
                messageButtonsPosition = MessageButtonsPosition.InsideMessage,
            )
        }

        composeRule.onNode(
            hasText("Ticket") and hasAnyAncestor(hasTestTag(CHAT_AGENT_MESSAGE_TAG)),
        ).assertIsDisplayed()
    }

    @Test
    fun drawsTheButtonsUnderTheBubbleByDefault() {
        composeRule.setContent {
            ChatMessageItem(messageWithButtons("Pick one", "Ticket"))
        }

        composeRule.onNodeWithText("Ticket").assertIsDisplayed()
        composeRule.onNode(
            hasText("Ticket") and hasAnyAncestor(hasTestTag(CHAT_AGENT_MESSAGE_TAG)),
        ).assertDoesNotExist()
    }

    @Test
    fun givesATailOnlyToTheBubbleThatShowsTheAvatar() {
        composeRule.setContent {
            ProvideChatTheme(ChatTheme.default().copy(messageTailSize = DpSize(48.dp, 24.dp))) {
                Column {
                    ChatMessageItem(message(role = MessageRole.User, content = "Hi"), showsAvatar = false)
                    ChatMessageItem(message(role = MessageRole.User, content = "Hi"), showsAvatar = true)
                }
            }
        }

        val bubbles = composeRule.onAllNodesWithTag(CHAT_USER_MESSAGE_TAG)
        val withoutTail = bubbles[0].getBoundsInRoot().let { it.bottom - it.top }
        val withTail = bubbles[1].getBoundsInRoot().let { it.bottom - it.top }
        assertEquals(24f, (withTail - withoutTail).value, 0.5f)
    }

    @Test
    fun givesTheWritingBubbleATailWhenTheAvatarSitsBelowIt() {
        composeRule.setContent {
            ProvideChatTheme(ChatTheme.default().copy(messageTailSize = DpSize(48.dp, 24.dp))) {
                Column {
                    AssistantWriting(avatar = YaloChatMessageAvatar.Text("Y"), avatarBelow = false) {
                        Text("Writing...")
                    }
                    AssistantWriting(avatar = YaloChatMessageAvatar.Text("Y"), avatarBelow = true) {
                        Text("Writing...")
                    }
                }
            }
        }

        val bubbles = composeRule.onAllNodesWithTag(CHAT_WRITING_BUBBLE_TAG)
        val beside = bubbles[0].getBoundsInRoot().let { it.bottom - it.top }
        val above = bubbles[1].getBoundsInRoot().let { it.bottom - it.top }
        assertEquals(24f, (above - beside).value, 0.5f)
    }

    @Test
    fun padsThePersonsBubbleWithTheThemePadding() {
        composeRule.setContent {
            Column {
                ChatMessageItem(message(role = MessageRole.User, content = "Hi"))
                ProvideChatTheme(ChatTheme.default().copy(userMessagePadding = PaddingValues(20.dp))) {
                    ChatMessageItem(message(role = MessageRole.User, content = "Hi"))
                }
            }
        }

        val bubbles = composeRule.onAllNodesWithTag(CHAT_USER_MESSAGE_TAG)
        val byDefault = bubbles[0].getBoundsInRoot().let { it.bottom - it.top }
        val padded = bubbles[1].getBoundsInRoot().let { it.bottom - it.top }
        assertEquals(16f, (padded - byDefault).value, 0.5f)
    }

    @Test
    fun padsTheAssistantBubbleWithTheThemePadding() {
        composeRule.setContent {
            Column {
                ChatMessageItem(message(role = MessageRole.Agent, content = "Hi"))
                ProvideChatTheme(ChatTheme.default().copy(assistantMessagePadding = PaddingValues(20.dp))) {
                    ChatMessageItem(message(role = MessageRole.Agent, content = "Hi"))
                }
            }
        }

        val bubbles = composeRule.onAllNodesWithTag(CHAT_AGENT_MESSAGE_TAG)
        val byDefault = bubbles[0].getBoundsInRoot().let { it.bottom - it.top }
        val padded = bubbles[1].getBoundsInRoot().let { it.bottom - it.top }
        assertEquals(40f, (padded - byDefault).value, 0.5f)
    }

    private fun messageWithButtons(content: String, vararg buttons: String) =
        message(role = MessageRole.Agent, content = content).copy(
            buttons = buttons.map { text ->
                MessageButton(text = text, type = MessageButtonType.Postback)
            },
        )

    private fun message(role: MessageRole, content: String) = ChatMessage(
        role = role,
        type = MessageType.Text,
        timestamp = 1_000L,
        content = content,
    )

    private fun messageWithLink(text: String, url: String?) =
        message(role = MessageRole.Agent, content = "Have a look").copy(
            buttons = listOf(MessageButton(text = text, type = MessageButtonType.Link, url = url)),
        )

    private fun uriHandler(open: (String) -> Unit) = object : UriHandler {
        override fun openUri(uri: String) {
            open(uri)
        }
    }
}
