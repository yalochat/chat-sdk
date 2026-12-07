# Theming

The Android Chat SDK exposes a `ChatTheme` that controls how the chat paints itself, without touching its internals.

Every value defaults to your app `MaterialTheme`, so a chat dropped into an app already follows that app's light and dark schemes.

## Table of contents

- [Usage](#usage)
- [Properties reference](#properties-reference)
  - [Window](#window)
  - [Font](#font)
  - [Header](#header)
  - [Footer and input](#footer-and-input)
  - [Messages](#messages)
  - [Quick replies](#quick-replies)
  - [Message buttons](#message-buttons)
  - [Carousels](#carousels)
  - [Typing indicator](#typing-indicator)
- [Light and dark](#light-and-dark)
- [Full theming example](#full-theming-example)

## Usage

Start from `ChatTheme.default()` and copy over only the values you want to change:

```kotlin
Chat(
    client = client,
    theme = ChatTheme.default().copy(
        headerBackground = Color(0xFF6200EE),
        onHeaderBackground = Color.White,
        userMessageBackground = Color(0xFFEDE7F6),
    ),
)
```

`ChatTheme.default()` is a composable function, so call it inside a composable. Everything you leave alone keeps following your `MaterialTheme`.

## Properties reference

Each color pair works the same way: the `background` value paints a surface and the matching `on...` value paints the text and icons drawn on it.

### Window

- **`background`** (`Color`): Background of the conversation area. Defaults to the Material `surface` color.
- **`onBackground`** (`Color`): Color used for content drawn on the conversation background. Defaults to the Material `onSurface` color.

### Font

- **`fontFamily`** (`FontFamily?`): Font used for all the text in the chat. Defaults to `null`, so the chat keeps the typography of your `MaterialTheme`. Sizes and weights stay the same, and code inside a message stays monospaced.

Add the font files to your app under `res/font`, then pass them in. Include every weight you want to see, since the chat draws some text in medium, semibold and bold:

```kotlin
val brandFont = FontFamily(
    Font(R.font.brand_regular, FontWeight.Normal),
    Font(R.font.brand_medium, FontWeight.Medium),
    Font(R.font.brand_bold, FontWeight.Bold),
)

Chat(
    client = client,
    theme = ChatTheme.default().copy(fontFamily = brandFont),
)
```

With `ChatView`, set it the same way:

```kotlin
chatView.theme = { default -> default.copy(fontFamily = brandFont) }
```

### Header

- **`headerBackground`** (`Color`): Background of the bar above the conversation. Defaults to the Material `surfaceContainer` color.
- **`onHeaderBackground`** (`Color`): Color of the channel name, the status line, the watermark, the back button and the avatar area. Defaults to the Material `onSurface` color.

### Footer and input

- **`footerBackground`** (`Color`): Background of the bar holding the message input. Defaults to the Material `surfaceContainer` color.
- **`onFooterBackground`** (`Color`): Color of the content in that bar. Defaults to the Material `onSurface` color.
- **`inputShape`** (`Shape`): Shape of the message input. Defaults to the Material `extraLarge` shape, which gives a fully rounded field.
- **`inputBorderColor`** (`Color`): Color of the line around the message input. That line goes around the place text is typed and the plus that picks a picture together, so the two read as one input. The recording bar that replaces the input follows it too. Defaults to the Material `outline` color.
- **`inputFieldBorderColor`** (`Color`): Color of the line around the place text is typed on its own, inside the one above. Defaults to transparent, so only the outer line shows. Set a color when you want the field and the plus told apart.
- **`inputScrollbarColor`** (`Color`): Color of the thin thumb on the trailing edge of the message input. The input grows with what is typed up to four lines, then the text scrolls inside it, and the thumb shows which part is in view. Nothing is drawn while everything fits. Defaults to the Material `outline` color. Left `Color.Unspecified`, it follows `inputBorderColor`.
- **`inputScrollbarWidth`** (`Dp`): Width of that thumb. Its ends stay fully rounded at any width. Defaults to `3.dp`. Set `0.dp` to hide it; the text still scrolls.
- **`inputBackground`** (`Color`): Fill of the message input, inside its line. The recording bar follows it too. Defaults to transparent, so the footer shows through.
- **`sendButtonBackground`** (`Color`): Fill of the round button after the input, both while it sends and while it records. Defaults to the Material `primary` color. While there is nothing to send it is drawn faded, the way a disabled Material button is.
- **`onSendButtonBackground`** (`Color`): Color of the icon on that button. Defaults to the Material `onPrimary` color.
- **`disabledSendButtonBackground`** (`Color`): Fill of that button while there is nothing to send. Defaults to `Color.Unspecified`, which draws it faded.
- **`onDisabledSendButtonBackground`** (`Color`): Color of its icon while there is nothing to send. Defaults to `Color.Unspecified`, which draws it faded.
- **`inputPlaceholderColor`** (`Color`): Color of the text the message input shows while it is empty. Defaults to the Material `onSurfaceVariant` color.

### Messages

- **`userMessageBackground`** (`Color`): Bubble background for messages the person sent. Defaults to the Material `surfaceContainerHigh` color.
- **`onUserMessageBackground`** (`Color`): Text color inside those bubbles. Defaults to the Material `onSurface` color.
- **`assistantMessageBackground`** (`Color`): Bubble background for messages the channel sent. Defaults to transparent, so what the channel says reads as the conversation itself rather than as a reply. Set a color to give it a bubble.
- **`onAssistantMessageBackground`** (`Color`): Text color for those messages. Defaults to the Material `onSurface` color.
- **`assistantMessageBorderColor`** (`Color`): Color of the line around those messages. Defaults to transparent.
- **`agentMessageBackground`**: Deprecated, use `assistantMessageBackground`.
- **`onAgentMessageBackground`**: Deprecated, use `onAssistantMessageBackground`.
- **`agentMessageShape`**: Deprecated, use `assistantMessageShape`.
- **`agentMessageBorderColor`**: Deprecated, use `assistantMessageBorderColor`.
- **`assistantMessagePadding`** (`PaddingValues`): Room between that bubble and what is inside it. Defaults to `PaddingValues(0.dp)`, so the text lines up with the conversation while there is no bubble. For the same room on every side, pass one value, for example `PaddingValues(20.dp)`.
- **`linkColor`** (`Color`): Color of the links inside a message the channel sent. Defaults to the Material `primary` color. See [Message formatting](../README.md#message-formatting) for what else a message can contain.
- **`userMessagePadding`** (`PaddingValues`): Room between the person's bubble and what is inside it. Defaults to `PaddingValues(horizontal = 16.dp, vertical = 12.dp)`. For the same room on every side, pass one value, for example `PaddingValues(20.dp)`.
- **`userMessageShape`** (`Shape`): Shape of the person's bubbles. Defaults to a rounded shape with a squared off bottom corner on the side the bubble sits.
- **`voiceWaveform`**: Not a property. A voice message draws its waveform in the text color of whatever it sits on, so it follows `onUserMessageBackground` in the person's bubbles, `onAssistantMessageBackground` in the channel's, and `onFooterBackground` while a recording is being made. The part of a note that has not been played yet is the same color, faded.
- **`assistantMessageShape`** (`Shape`): Shape of the channel's bubbles. Defaults to a rectangle, which is invisible while the background is transparent. Set it along with `assistantMessageBackground` when you want those messages bubbled.
- The `assistantMessage*` bubble values above also draw the bubble around the typing indicator, so it looks like the message it turns into.
- **`messageTailSize`** (`DpSize`): Size of a triangle under the bubble that shows the avatar, pointing down at it, like a speech bubble. Its straight side sits where the rounding of the bottom corner ends. Defaults to `DpSize.Zero`, which draws none. The typing indicator bubble gets it too while its avatar sits below it, with `typingIndicatorAvatarPosition` set to below. For example `DpSize(48.dp, 24.dp)`.
- **`feedbackButtonColor`** (`Color`): Color of the thumbs up and thumbs down under the channel's replies. The one picked is drawn filled. Defaults to `Color.Unspecified`, which follows `onBackground`.
- **`timestampColor`** (`Color`): Color of the time shown inside each message with `showTimestamps` on in the client config, and of the day shown above the first message of each day. Defaults to the Material `onSurfaceVariant` color.
- **`imageShape`** (`Shape`): Shape a picture is cut to inside a message. Defaults to a rounded shape. See [Image messages](../README.md#image-messages).

### Quick replies

These paint the chips the person taps to answer.

- **`quickReplyBackground`** (`Color`): Background of a chip. Defaults to transparent. Set a color to fill it.
- **`onQuickReplyBackground`** (`Color`): Color of the text on a chip. Defaults to the Material `onSurface` color.
- **`quickReplyBorderColor`** (`Color`): Color of the line around a chip. Defaults to the Material `outline` color.
- **`quickReplyShape`** (`Shape`): Shape of a chip. Defaults to a fully rounded shape.

### Message buttons

These paint the buttons stacked under a message, both the ones that answer the channel and the links that open a page. A link also shows an arrow in the text color. The last button the person tapped on a message stays highlighted, links excluded.

- **`postbackBackground`** (`Color`): Background of a button. Defaults to transparent. Set a color to fill it.
- **`onPostbackBackground`** (`Color`): Color of the text on a button. Defaults to the Material `onSurface` color.
- **`postbackBorderColor`** (`Color`): Color of the line around a button. Defaults to the Material `outline` color.
- **`postbackShape`** (`Shape`): Shape of a button. Defaults to a lightly rounded shape.
- **`selectedPostbackBackground`** (`Color`): Background of the button the person tapped. Defaults to the Material `secondaryContainer` color.
- **`onSelectedPostbackBackground`** (`Color`): Color of the text on the button the person tapped. Defaults to the Material `onSecondaryContainer` color.
- **`selectedPostbackBorderColor`** (`Color`): Color of the line around the button the person tapped. Defaults to `Color.Unspecified`, which keeps `postbackBorderColor`.

### Carousels

These paint the cards of a carousel message. Their buttons use the postback values above, and the one the person tapped is highlighted with the `selectedPostback*` values.

- **`carouselCardBackground`** (`Color`): Background of a card. Defaults to the Material `surface` color.
- **`onCarouselCardBackground`** (`Color`): Color of the title on a card. Defaults to the Material `onSurface` color.
- **`carouselCardBorderColor`** (`Color`): Color of the line around a card. Defaults to the Material `outlineVariant` color.

### Avatars

These paint the round avatars beside the messages when they show text. See [Message avatars](../README.md#message-avatars).

- **`userAvatarBackground`** (`Color`): Background of the person's avatar. Defaults to the Material `secondaryContainer` color.
- **`onUserAvatarBackground`** (`Color`): Color of the text on it. Defaults to the Material `onSecondaryContainer` color.
- **`assistantAvatarBackground`** (`Color`): Background of the channel's avatar. Defaults to the Material `primaryContainer` color.
- **`onAssistantAvatarBackground`** (`Color`): Color of the text on it. Defaults to the Material `onPrimaryContainer` color.

### Typing indicator

- **`typingIndicatorDotColor`** (`Color`): Color of the typing indicator shown while the chat waits for a reply: the animated dots, or the "Writing..." text. Defaults to the Material `onSurfaceVariant` color.

## Light and dark

Because the defaults read from `MaterialTheme`, a chat with no theme of its own switches with your app. If you override a value, you own it in both schemes, so read your own colors rather than hardcoding them:

```kotlin
Chat(
    client = client,
    theme = ChatTheme.default().copy(
        headerBackground = MaterialTheme.colorScheme.primaryContainer,
        onHeaderBackground = MaterialTheme.colorScheme.onPrimaryContainer,
    ),
)
```

Reading from your own color scheme keeps the chat correct when the device switches to dark mode, since your scheme already changed with it.

## Full theming example

```kotlin
import ai.yalo.chat.sdk.ui.Chat
import ai.yalo.chat.sdk.ui.theme.ChatTheme

@Composable
fun BrandedChat(client: YaloChatClient) {
    val brand = Color(0xFF6200EE)
    Chat(
        client = client,
        theme = ChatTheme.default().copy(
            background = MaterialTheme.colorScheme.surface,
            onBackground = MaterialTheme.colorScheme.onSurface,
            headerBackground = brand,
            onHeaderBackground = Color.White,
            footerBackground = MaterialTheme.colorScheme.surface,
            onFooterBackground = MaterialTheme.colorScheme.onSurface,
            userMessageBackground = brand,
            onUserMessageBackground = Color.White,
            assistantMessageBackground = MaterialTheme.colorScheme.surfaceContainer,
            onAssistantMessageBackground = MaterialTheme.colorScheme.onSurface,
            typingIndicatorDotColor = brand,
            linkColor = brand,
            quickReplyBackground = Color.Transparent,
            onQuickReplyBackground = brand,
            quickReplyBorderColor = brand,
            postbackBackground = Color.Transparent,
            onPostbackBackground = brand,
            postbackBorderColor = brand,
            inputShape = RoundedCornerShape(8.dp),
            inputBorderColor = brand,
            inputBackground = MaterialTheme.colorScheme.surface,
            sendButtonBackground = brand,
            onSendButtonBackground = Color.White,
            userMessageShape = RoundedCornerShape(16.dp),
            assistantMessageShape = RoundedCornerShape(16.dp),
            imageShape = RoundedCornerShape(8.dp),
            quickReplyShape = RoundedCornerShape(16.dp),
            postbackShape = RoundedCornerShape(8.dp),
        ),
    )
}
```
