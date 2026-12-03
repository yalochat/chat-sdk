# Theming

The Webchat SDK exposes CSS custom properties (variables) that let you customize the look and feel of the chat widget without modifying its internals. Set these variables on the `:root` selector or on a parent element wrapping the chat widget.

## Table of contents

- [Usage](#usage)
- [Variables reference](#variables-reference)
  - [Window](#window)
  - [Icons](#icons)
  - [Spacing](#spacing)
  - [Header](#header)
  - [Text input](#text-input)
  - [Buttons](#buttons)
  - [Messages](#messages)
  - [Loading and typing indicators](#loading-and-typing-indicators)
  - [Voice and audio](#voice-and-audio)
  - [Attachments](#attachments)
  - [Image and video messages](#image-and-video-messages)
  - [Assistant messages](#assistant-messages)
  - [Message buttons](#message-buttons)
  - [Feedback buttons](#feedback-buttons)
  - [Message avatars](#message-avatars)
  - [Quick replies](#quick-replies)
  - [Carousel messages](#carousel-messages)
  - [Product messages](#product-messages)
  - [Product cards](#product-cards)
  - [Product pricing](#product-pricing)
  - [Product confirmation](#product-confirmation)
  - [Numeric input](#numeric-input)
- [Full theming example](#full-theming-example)

## Usage

Override any variable in your own stylesheet:

```css
:root {
  --yalo-chat-send-btn-background: #6200ee;
  --yalo-chat-header-background: #6200ee;
  --yalo-chat-header-color: #ffffff;
  --yalo-chat-font: 'Inter', sans-serif;
}
```

Every variable includes a built-in fallback, so the widget renders correctly even if no overrides are provided.

## Variables reference

### Window

```css
:root {
  /* Width of the chat window. Defaults to `auto`, so the chat fills the
     container element referenced by `target`. Set an explicit size (for
     example on `yalo-chat-window`) when you want the chat to size itself
     instead of its container, such as in a floating popup. */
  --yalo-chat-width: auto;

  /* Height of the chat window. Behaves like `--yalo-chat-width`. */
  --yalo-chat-height: auto;

  /* Background color of the main chat window body. */
  --yalo-chat-background: #ffffff;

  /* Border radius applied to the chat window corners.
     Controls how rounded the widget frame appears. */
  --yalo-chat-corner-radius: 12px;

  /* Font family used across the entire chat widget.
     Set this to match your site typography. */
  --yalo-chat-font: sans-serif;
}
```

### Icons

The widget renders icons as font ligatures. By default it uses Material Symbols Outlined (loaded by the host page) and each icon name maps to a ligature in that font. Override the variables below to point at a different font, or to swap individual glyphs to other ligatures in the same font.

To replace an icon with your own SVG image instead of a font glyph, use the `icons` configuration object. See [Icons](icons.md).

```css
:root {
  /* Font family used to render every icon in the widget.
     Replace it to switch to a different icon font
     (e.g. Tabler Icons, Phosphor). */
  --yalo-chat-icon-font-family: 'Material Symbols Outlined';

  /* Font weight applied to every icon in the widget.
     With variable icon fonts (e.g. Material Symbols) this maps to
     the weight axis, letting you render thinner or bolder glyphs. */
  --yalo-chat-icon-font-weight: normal;

  /* Glyph rendered in the chat header close button. */
  --yalo-chat-icon-close: 'close';

  /* Glyph rendered in the send action button. */
  --yalo-chat-icon-send: 'send';

  /* Glyph rendered in the microphone action button. */
  --yalo-chat-icon-mic: 'mic';

  /* Glyph rendered in the attachment button next to the input. */
  --yalo-chat-icon-attachment: 'add';

  /* Glyph rendered on the play control of voice messages. */
  --yalo-chat-icon-play: 'play_arrow';

  /* Glyph rendered on the pause control of voice messages. */
  --yalo-chat-icon-pause: 'pause';

  /* Glyph rendered next to the file name on attachment messages. */
  --yalo-chat-icon-document: 'description';

  /* Glyph rendered inside assistant link buttons. */
  --yalo-chat-icon-arrow-forward: 'arrow_forward';

  /* Glyph rendered next to messages that failed to send. */
  --yalo-chat-icon-error: 'error';

  /* Glyph rendered after adding a product to the cart
     or confirming a product confirmation card. */
  --yalo-chat-icon-check: 'check';

  /* Glyph rendered on the thumbs up feedback button. */
  --yalo-chat-icon-thumb-up: 'thumb_up';

  /* Glyph rendered on the thumbs down feedback button. */
  --yalo-chat-icon-thumb-down: 'thumb_down';
}
```

### Spacing

```css
:root {
  /* Vertical gap between stacked UI elements (messages, sections).
     Increase to give the chat a more spacious layout. */
  --yalo-chat-column-item-space: 8px;

  /* Horizontal gap between inline UI elements (icons, buttons).
     Increase to widen the space between side-by-side items. */
  --yalo-chat-row-item-space: 8px;
}
```

### Header

```css
:root {
  /* Background color of the chat header bar
     where the channel name is displayed. */
  --yalo-chat-header-background: #f1f5fc;

  /* Padding inside the chat header bar. Accepts any valid CSS `padding`
     shorthand. */
  --yalo-chat-header-padding: 12px 16px;

  /* Text color for the channel name and status text in the header. */
  --yalo-chat-header-color: #010101;

  /* Font size of the channel name (header title). */
  --yalo-chat-header-title-font-size: 1.2rem;

  /* Font weight of the channel name (header title). */
  --yalo-chat-header-title-font-weight: 600;

  /* Font size of the "by Yalo" watermark shown in the header.
     Rendered when the `yaloWatermark` config property is `header-left`
     or `header-right`. */
  --yalo-chat-header-watermark-font-size: 0.7rem;

  /* Font weight of the "by" text in the watermark. */
  --yalo-chat-header-watermark-font-weight: 400;

  /* Font weight of the bold "Yalo" brand name in the watermark. */
  --yalo-chat-header-watermark-brand-font-weight: 700;

  /* Text color of the "by Yalo" watermark. */
  --yalo-chat-header-watermark-color: #747474;

  /* Display of the chat header bar. Set to `none` to hide the header.
     This is the CSS equivalent of the `hideHeader` config property. */
  --yalo-chat-header-display: flex;

  /* Color of the close button icon in the header. */
  --yalo-chat-close-btn-color: #010101;

  /* Display of the close button in the header. Set to `none` to hide it.
     This is the CSS equivalent of the `hideCloseButton` config property. */
  --yalo-chat-close-btn-display: flex;

  /* Font size of the Material Symbols icons rendered inside the header
     (close button). */
  --yalo-chat-header-icon-font-size: 1.5rem;

  /* Width of the header image icon (the logo shown next to the title). */
  --yalo-chat-header-icon-width: 3rem;

  /* Height of the header image icon. Defaults to `auto` so the image keeps
     its aspect ratio. */
  --yalo-chat-header-icon-height: auto;

  /* Border radius of the chat header bar. Accepts any CSS border-radius
     shorthand, so you can round just the top corners with values like
     `12px 12px 0 0`. */
  --yalo-chat-header-border-radius: 0;

  /* Border around the header bar. Accepts any valid CSS border value
     (width, style, color). Applies to all four sides. Defaults to `none`. */
  --yalo-chat-header-border: none;

  /* Per-side header borders. Each one overrides --yalo-chat-header-border
     for that side only, so you can render just a bottom border without
     setting the others. Each defaults to --yalo-chat-header-border. */
  --yalo-chat-header-border-top: none;
  --yalo-chat-header-border-right: none;
  --yalo-chat-header-border-bottom: none;
  --yalo-chat-header-border-left: none;
}
```

### Text input

```css
:root {
  /* Full border shorthand for the form wrapping the input and action button
     inside the footer. Accepts any valid CSS border value (width, style,
     color). Defaults to `none`. */
  --yalo-chat-form-border: none;

  /* Border radius of the footer form. Defaults to `0`. */
  --yalo-chat-form-border-radius: 0;

  /* Background color of the footer form that wraps the input and action
     button. Defaults to `transparent`. */
  --yalo-chat-form-background: transparent;

  /* Padding inside the footer form, between its border and the input and
     action button. Accepts any valid CSS `padding` shorthand. Defaults to
     `0`. */
  --yalo-chat-form-padding: 0;

  /* Padding of the footer, around the form that wraps the input and action
     button. Accepts any valid CSS `padding` shorthand. */
  --yalo-chat-footer-padding: 8px;

  /* Border around the footer, separating it from the message list.
     Accepts any valid CSS border value (width, style, color).
     Applies to all four sides. Defaults to `none`. */
  --yalo-chat-footer-border: none;

  /* Per-side footer borders. Each one overrides --yalo-chat-footer-border
     for that side only, so you can render just a top border, or a top and
     bottom border, without setting the others. Each defaults to
     --yalo-chat-footer-border. */
  --yalo-chat-footer-border-top: 1px solid #e8e8e8;
  --yalo-chat-footer-border-right: 1px solid #e8e8e8;
  --yalo-chat-footer-border-bottom: 1px solid #e8e8e8;
  --yalo-chat-footer-border-left: 1px solid #e8e8e8;

  /* Full border shorthand for the message input field.
     Accepts any valid CSS border value (width, style, color). */
  --yalo-chat-input-border: 1px solid #e8e8e8;

  /* Border radius of the message input field.
     The default produces a pill shape.
     Lower values make it more rectangular. */
  --yalo-chat-input-border-radius: 25.5px;

  /* Padding inside the message input box, around the editable text area.
     Accepts any valid CSS `padding` shorthand. Defaults to `8px`. */
  --yalo-chat-input-padding: 8px;

  /* Font size of the text typed into the message input field. */
  --yalo-chat-input-font-size: 16px;

  /* Color of the placeholder shown inside the message input field when empty. */
  --yalo-chat-input-placeholder-color: #757575;

  /* Color of the scrollbar thumb shown inside the message input field
     when the typed text is tall enough to scroll. */
  --yalo-chat-input-scrollbar-color: #bdbdbd;

  /* Background color of the scrollbar track inside the message input field.
     Defaults to transparent so it blends with the input. */
  --yalo-chat-input-scrollbar-track-color: transparent;
}
```

### Buttons

```css
:root {
  /* Background color of the send button.
     Also used as the accent color for links inside assistant messages. */
  --yalo-chat-send-btn-background: #2207f1;

  /* Icon/text color inside the send button. */
  --yalo-chat-send-btn-color: white;

  /* Color of the attachment (file picker) button next to the input field. */
  --yalo-chat-attachment-button-color: #7c8086;

  /* Width and height of the round send/mic action button. */
  --yalo-chat-action-button-size: 2.5rem;

  /* Font size of the Material Symbols icons inside the footer
     (send, mic, attachment). */
  --yalo-chat-footer-icon-font-size: 1.5rem;
}
```

### Messages

```css
:root {
  /* Background color of message bubbles sent by the user.
     Assistant message bubbles are transparent by default. */
  --yalo-chat-user-message-background: #f9fafc;

  /* Text color inside message bubbles sent by the user. */
  --yalo-chat-user-message-color: #181818;

  /* Font size of the text inside user message bubbles. */
  --yalo-chat-user-message-font-size: 1rem;

  /* Font weight of the text inside user message bubbles. */
  --yalo-chat-user-message-font-weight: normal;

  /* Border radius of user message bubbles (text, voice, and image).
     Accepts any CSS border-radius shorthand, so you can round corners
     individually with values like `8px 8px 2px 8px`.
     Defaults to `1.125rem 1.125rem 0.25rem 1.125rem`. */
  --yalo-chat-user-message-border-radius: 1.125rem 1.125rem 0.25rem 1.125rem;

  /* Color of the error icon shown on messages that failed to send. */
  --yalo-chat-user-message-error-color: #a01600;

  /* Text color of the "Not delivered" label
     shown below messages that failed to send. */
  --yalo-chat-user-message-error-text-color: #461a1a;

  /* Padding inside user message bubbles (text and voice).
     Accepts any valid CSS `padding` shorthand
     (one, two, three, or four length values).
     Lower it when embedding the chat in a narrow column
     so the bubble does not eat too much horizontal space. */
  --yalo-chat-bubble-padding: 0.5rem 0.75rem;

  /* Font size of the Material Symbols icons rendered inside user message
     bubbles (the error indicator). */
  --yalo-chat-user-message-icon-font-size: 1.25rem;

  /* Color of the scrollbar thumb shown on the message list when the
     conversation is tall enough to scroll. */
  --yalo-chat-message-list-scrollbar-color: #bdbdbd;

  /* Background color of the message list scrollbar track.
     Defaults to transparent so it blends with the conversation area. */
  --yalo-chat-message-list-scrollbar-track-color: transparent;
}
```

### Loading and typing indicators

```css
:root {
  /* Border color of the loading spinner shown while content
     (messages, images, videos) is being fetched. */
  --yalo-chat-spinner-color: #2207f1;

  /* Color of the typing indicator shown while the assistant is
     composing a response: the animated dots, or the "Writing..."
     text when typingIndicatorType is "text". */
  --yalo-chat-dot-color: #2207f1;

  /* Margin around the history spinner shown while older messages are
     fetched. Accepts any valid CSS `margin` shorthand. Defaults to `0`. */
  --yalo-chat-loader-margin: 0;

  /* Margin around the typing indicator shown while the assistant is
     composing a response. Accepts any valid CSS `margin` shorthand.
     Defaults to `0`. */
  --yalo-chat-writing-loader-margin: 0;
}
```

### Voice and audio

The color of the waveform bars is not a CSS variable. Because the bars are
drawn on a `<canvas>`, set it through the `audioWaveformColor` client config
option instead (see the README configuration reference).

```css
:root {
  /* Color of the play/pause button on voice message bubbles. */
  --yalo-chat-play-button-color: #7c8086;

  /* Color of the close (cancel) button displayed
     on the waveform recorder overlay. */
  --yalo-chat-waveform-close-button-color: #7c8086;

  /* Color of the elapsed-time text displayed
     next to the waveform while recording. */
  --yalo-chat-waveform-timer-color: #7c8086;

  /* Font size of the Material Symbols icons inside voice message bubbles
     (play/pause). */
  --yalo-chat-voice-message-icon-font-size: 1.5rem;

  /* Font size of the Material Symbols icons rendered on the waveform
     recorder overlay (cancel button). */
  --yalo-chat-waveform-icon-font-size: 1.5em;

  /* Maximum rendered width of the waveform canvas. Caps how wide the bars
     can stretch on large screens; the canvas remains right-aligned within
     the recorder row. */
  --yalo-chat-waveform-max-width: 12rem;
}
```

### Attachments

```css
:root {
  /* Color of the file-type icon shown inside attachment message bubbles. */
  --yalo-chat-attachment-icon-color: #7c8086;

  /* Font size of the Material Symbols icon shown next to the file name. */
  --yalo-chat-attachment-message-icon-font-size: 1.5rem;
}
```

### Image and video messages

These apply to image and video messages sent by either the user or the
assistant. Image and video captions use the assistant message font, so they
follow `--yalo-chat-assistant-message-font-size` and
`--yalo-chat-assistant-message-font-weight`.

```css
:root {
  /* Border radius of image messages. Accepts any CSS border-radius
     shorthand. */
  --yalo-chat-image-border-radius: 1.125rem;

  /* Padding of the caption shown below an image message. Accepts any valid
     CSS `padding` shorthand. */
  --yalo-chat-image-caption-padding: 0.5rem 0.75rem;

  /* Border radius of video messages. Accepts any CSS border-radius
     shorthand. */
  --yalo-chat-video-border-radius: 1.125rem;

  /* Padding of the caption shown below a video message. Accepts any valid
     CSS `padding` shorthand. */
  --yalo-chat-video-caption-padding: 0.5rem 0.75rem;
}
```

### Assistant messages

```css
:root {
  /* Text color of the assistant message body and header. */
  --yalo-chat-assistant-message-color: #181818;

  /* Font size of the assistant message text body. */
  --yalo-chat-assistant-message-font-size: 1rem;

  /* Font weight of the assistant message text body. */
  --yalo-chat-assistant-message-font-weight: normal;

  /* Padding inside each assistant message. Accepts any valid CSS `padding`
     shorthand. Defaults to `0 0 0 0.5rem` (a small left inset). */
  --yalo-chat-assistant-message-padding: 0 0 0 0.5rem;

  /* Background color of the assistant text message bubble. Applies only to
     the text body, so buttons and quick replies stay outside the bubble.
     Defaults to `transparent`. */
  --yalo-chat-assistant-message-background: transparent;

  /* Border of the assistant text message bubble. Accepts any valid CSS
     border value (width, style, color). Defaults to `none`. */
  --yalo-chat-assistant-message-border: none;

  /* Border radius of the assistant text message bubble. Accepts any CSS
     border-radius shorthand, so you can round corners individually with
     values like `8px 8px 8px 2px`. Defaults to `0`. */
  --yalo-chat-assistant-message-border-radius: 0;

  /* Padding inside the assistant text message bubble. Accepts any valid CSS
     `padding` shorthand. Defaults to `0`. */
  --yalo-chat-assistant-message-bubble-padding: 0;

  /* The four bubble variables above also draw the bubble around the typing
     indicator, so it looks like the assistant message it turns into. */

  /* Color of links and link buttons inside assistant messages. */
  --yalo-chat-link-button-color: #2207f1;

  /* Font weight of the optional header rendered above an assistant message body. */
  --yalo-chat-message-header-font-weight: bold;

  /* Text color of the optional footer rendered below an assistant message body. */
  --yalo-chat-message-footer-color: #7c8086;

  /* Font size of the optional footer rendered below an assistant message body. */
  --yalo-chat-message-footer-font-size: 0.75em;

  /* Font size of the Material Symbols icons rendered inside assistant
     messages (e.g. the loading spinner glyph). */
  --yalo-chat-assistant-message-icon-font-size: 1rem;

  /* Duration of the fade and slide-up animation played when a new
     assistant message appears. */
  --yalo-chat-message-appear-duration: 0.3s;
}
```

### Message buttons

Buttons attached to assistant messages, rendered below the body.

When the person clicks a postback button, it stays highlighted with the selected colors below. Clicking another postback button on the same message moves the highlight to it. The highlight is kept after a reload. Link buttons are never highlighted.

```css
:root {
  /* Border color around each button. */
  --yalo-chat-buttons-border-color: #9db1c8;

  /* Gap between buttons. */
  --yalo-chat-buttons-gap: 0.5rem;

  /* Padding inside each button. */
  --yalo-chat-buttons-padding: 0.5rem;

  /* Border radius for each button. */
  --yalo-chat-buttons-border-radius: 0.5rem;

  /* Background color for each button. */
  --yalo-chat-buttons-background: transparent;

  /* Background color for each button on hover. */
  --yalo-chat-buttons-hover-background: #dde4ec;

  /* Text color for each button. */
  --yalo-chat-buttons-color: #111111;

  /* Font size for button text. */
  --yalo-chat-buttons-font-size: 0.875rem;

  /* Background color of the postback button the person clicked last. */
  --yalo-chat-buttons-selected-background: #dde4ec;

  /* Text color of the postback button the person clicked last. */
  --yalo-chat-buttons-selected-color: #111111;
}
```

### Feedback buttons

Thumbs up and thumbs down buttons rendered under assistant text messages. Hide them with the `hideFeedbackButtons` config option. Their size follows `--yalo-chat-assistant-message-icon-font-size`.

```css
:root {
  /* Icon color of a feedback button that is not selected. */
  --yalo-chat-feedback-button-color: #7c8086;

  /* Icon color of the selected feedback button. */
  --yalo-chat-feedback-button-selected-color: #181818;

  /* Background color of a feedback button on hover. */
  --yalo-chat-feedback-button-hover-background: #dde4ec;

  /* Background color of the selected feedback button when its icon is
     replaced with an image through the icons config. */
  --yalo-chat-feedback-button-selected-background: #dde4ec;
}
```

### Message avatars

Avatars drawn beside the user and assistant messages. Set them with the `userMessageAvatar` and `assistantMessageAvatar` config options. The colors only show for text avatars.

```css
:root {
  /* Width and height of the avatar circle. */
  --yalo-chat-avatar-size: 2rem;

  /* Font size and weight of the text. */
  --yalo-chat-avatar-font-size: 0.875rem;
  --yalo-chat-avatar-font-weight: 600;

  /* Background and text color of the user avatar. */
  --yalo-chat-user-avatar-background: #dde4ec;
  --yalo-chat-user-avatar-color: #181818;

  /* Background and text color of the assistant avatar. */
  --yalo-chat-assistant-avatar-background: #2207f1;
  --yalo-chat-assistant-avatar-color: #ffffff;
}
```

### Quick replies

Reply-type buttons attached to the latest agent message render as chips in an emerging section above the input. Once a newer message arrives, those reply buttons render inline like postback buttons.

When `quickReplyType` is set to `"inline"`, reply-type buttons render as chips directly under their own message instead, left aligned, using the same chip styles below. They appear instantly, since they show up together with the assistant message itself, but fade out when a reply is chosen, controlled by `--yalo-chat-quick-replies-animation-duration`.

When `welcomeMessageType` is set to `"verticalQuickReplies"` (see the README configuration reference), the welcome message's chips render inline as well, but stacked one per line and centered, using the same chip variables below plus `--yalo-chat-vertical-quick-replies-chip-max-width` to cap their width.

```css
:root {
  /* Gap between quick reply chips. */
  --yalo-chat-quick-replies-gap: 0.5rem;

  /* Padding around the chip row. */
  --yalo-chat-quick-replies-padding: 0.5rem;

  /* Top border separating the quick replies from the message list. */
  --yalo-chat-quick-replies-border: 1px solid #e8e8e8;

  /* Padding inside each chip. */
  --yalo-chat-quick-replies-chip-padding: 0.5rem 0.75rem;

  /* Border color around each chip. */
  --yalo-chat-quick-replies-chip-border-color: #9db1c8;

  /* Border radius for each chip. */
  --yalo-chat-quick-replies-chip-border-radius: 1.125rem;

  /* Background color for each chip. */
  --yalo-chat-quick-replies-chip-background: transparent;

  /* Background color for each chip on hover. */
  --yalo-chat-quick-replies-chip-hover-background: #dde4ec;

  /* Text color for each chip. */
  --yalo-chat-quick-replies-chip-color: #111111;

  /* Font size for chip text. */
  --yalo-chat-quick-replies-chip-font-size: 0.875rem;

  /* Font weight for chip text. */
  --yalo-chat-quick-replies-chip-font-weight: normal;

  /* Duration of the open and close animation. */
  --yalo-chat-quick-replies-animation-duration: 0.3s;

  /* Max width of a single quick reply chip when welcomeMessageType is
     set to "verticalQuickReplies". */
  --yalo-chat-vertical-quick-replies-chip-max-width: 20rem;

  /* Width of the channel image shown above the welcome message. */
  --yalo-chat-welcome-image-width: 3rem;

  /* Height of the channel image shown above the welcome message. Defaults to
     `auto` so the image keeps its aspect ratio. */
  --yalo-chat-welcome-image-height: auto;

  /* The welcome message rendered with welcomeMessageType set to
     "verticalQuickReplies" has no text bubble by default, so the regular
     assistant message bubble variables do not apply to it. Set the
     variables below to give that first message its own bubble. */

  /* Background color of the vertical quick replies welcome message bubble.
     Defaults to `transparent`. */
  --yalo-chat-vertical-quick-replies-message-background: transparent;

  /* Border of the vertical quick replies welcome message bubble. Accepts any
     valid CSS border value (width, style, color). Defaults to `none`. */
  --yalo-chat-vertical-quick-replies-message-border: none;

  /* Border radius of the vertical quick replies welcome message bubble.
     Accepts any CSS border-radius shorthand. Defaults to `0`. */
  --yalo-chat-vertical-quick-replies-message-border-radius: 0;

  /* Padding inside the vertical quick replies welcome message bubble.
     Accepts any valid CSS `padding` shorthand. Defaults to `0`. */
  --yalo-chat-vertical-quick-replies-message-bubble-padding: 0;
}
```

### Carousel messages

Carousel cards scroll horizontally. Their buttons use the
[Message buttons](#message-buttons) variables.

```css
:root {
  /* Gap between carousel cards. */
  --yalo-chat-carousel-gap: 0.75rem;

  /* Background color for carousel cards. */
  --yalo-chat-carousel-card-background: #ffffff;

  /* Border color for carousel cards. */
  --yalo-chat-carousel-card-border-color: #dde4ec;

  /* Border radius for carousel cards. */
  --yalo-chat-carousel-card-border-radius: 1rem;

  /* Padding around the title and buttons of a card. */
  --yalo-chat-carousel-card-padding: 0.75rem;

  /* Font size of the card title. */
  --yalo-chat-carousel-card-title-font-size: 1rem;

  /* Font weight of the card title. */
  --yalo-chat-carousel-card-title-font-weight: 600;

  /* Background shown behind the card image or video while it loads. */
  --yalo-chat-carousel-media-background: #dde4ec;
}
```

### Product messages

```css
:root {
  /* Background color for product cards. */
  --yalo-chat-product-message-card-background: #ffffff;

  /* Border color for product cards. */
  --yalo-chat-product-message-card-border-color: #dde4ec;

  /* Border radius for product cards. */
  --yalo-chat-product-message-card-radius: 1rem;

  /* Padding inside product cards. */
  --yalo-chat-product-message-card-padding: 1rem;

  /* Gap between product cards. */
  --yalo-chat-product-message-gap: 1rem;

  /* Color of the "Show more/less" toggle button. */
  --yalo-chat-product-message-expand-color: #2207f1;
}
```

### Product cards

```css
:root {
  /* Color of the product title text. */
  --yalo-chat-product-title-color: #111111;

  /* Font size for the product title. */
  --yalo-chat-product-title-size: 1rem;

  /* Color of the subunits label text. */
  --yalo-chat-product-subunits-color: #7c8086;

  /* Font size for the subunits label. */
  --yalo-chat-product-subunits-size: 0.875rem;

  /* Border radius for the product image. */
  --yalo-chat-product-image-radius: 0.125em;

  /* Gap between the product image and product details. */
  --yalo-chat-product-gap: 0.5rem;

  /* Background color of the cart call-to-action button before it is added. */
  --yalo-chat-product-card-button-background: #111111;

  /* Text color of the cart call-to-action button before it is added. */
  --yalo-chat-product-card-button-color: #ffffff;

  /* Background color of the cart button while the product is in the cart. */
  --yalo-chat-product-card-button-background-clicked: #0b996d;

  /* Text color of the cart button while the product is in the cart. */
  --yalo-chat-product-card-button-color-clicked: #ffffff;

  /* Border shorthand applied to the cart button. */
  --yalo-chat-product-card-button-border: none;

  /* Border radius of the cart button. */
  --yalo-chat-product-card-button-border-radius: 0.5rem;

  /* Padding inside the cart button. */
  --yalo-chat-product-card-button-padding: 0.5rem;

  /* Font size of the cart button label. */
  --yalo-chat-product-card-button-font-size: 0.875rem;

  /* Font size of the check icon shown when the product is in the cart. */
  --yalo-chat-product-card-button-icon-font-size: 1rem;
}
```

### Product pricing

```css
:root {
  /* Background color of the price pill. */
  --yalo-chat-product-price-background: #eef2f7;

  /* Text color for the product price when it is not discounted. */
  --yalo-chat-product-price-color: #111111;

  /* Text color for the discounted price shown when a product is on sale. */
  --yalo-chat-product-price-sale-color: #d32f2f;

  /* Color of the struck-through original price. */
  --yalo-chat-product-price-strike-color: #7c8086;

  /* Color of the per-subunit price text. */
  --yalo-chat-product-price-per-subunit-color: #7c8086;

  /* Padding inside the price pill. */
  --yalo-chat-product-price-padding: 0.3125em;

  /* Border radius of the price pill. */
  --yalo-chat-product-price-radius: 2.0625em;

  /* Gap between price elements. */
  --yalo-chat-product-price-gap: 0.5em;

  /* Font size for price text. */
  --yalo-chat-product-price-font-size: 0.875rem;
}
```

### Product confirmation

```css
:root {
  /* Vertical gap between title, body, button, and footer. */
  --yalo-chat-product-confirmation-gap: 0.75rem;

  /* Color of the bold title rendered at the top of the card. Defaults to the
     assistant message color so the card matches assistant messages. */
  --yalo-chat-product-confirmation-title-color: var(
    --yalo-chat-assistant-message-color,
    #181818
  );

  /* Font weight applied to the title. */
  --yalo-chat-product-confirmation-title-font-weight: bold;

  /* Color of the body text. Defaults to the assistant message color so the
     card matches assistant messages. The title and body also use
     --yalo-chat-assistant-message-font-size and
     --yalo-chat-assistant-message-font-weight for their font. */
  --yalo-chat-product-confirmation-body-color: var(
    --yalo-chat-assistant-message-color,
    #181818
  );

  /* Background color of the call-to-action button before it is clicked. */
  --yalo-chat-product-confirmation-button-background: #111111;

  /* Text color of the call-to-action button before it is clicked. */
  --yalo-chat-product-confirmation-button-color: #ffffff;

  /* Background color of the call-to-action button after it has been clicked. */
  --yalo-chat-product-confirmation-button-background-clicked: #0b996d;

  /* Text color of the call-to-action button after it has been clicked. */
  --yalo-chat-product-confirmation-button-color-clicked: #ffffff;

  /* Full border shorthand for the call-to-action button.
     Accepts any valid CSS border value (e.g. `1px solid #111111`).
     Defaults to `none` so the button reads as a solid pill. */
  --yalo-chat-product-confirmation-button-border: none;

  /* Border radius of the call-to-action button. */
  --yalo-chat-product-confirmation-button-border-radius: 0.5rem;

  /* Padding inside the call-to-action button. */
  --yalo-chat-product-confirmation-button-padding: 0.5rem;

  /* Font size of the call-to-action button label. */
  --yalo-chat-product-confirmation-button-font-size: 0.875rem;

  /* Color of the underlined footer link. */
  --yalo-chat-product-confirmation-footer-color: #444444;

  /* Font size of the underlined footer link. */
  --yalo-chat-product-confirmation-footer-font-size: 0.875rem;

  /* Font size of the check icon shown on the call-to-action button
     after it has been clicked. */
  --yalo-chat-product-confirmation-icon-font-size: 1rem;
}
```

### Numeric input

```css
:root {
  /* Color of the increment/decrement button icons. */
  --yalo-chat-numeric-icon-color: #334155;

  /* Background color of the increment/decrement buttons on hover. */
  --yalo-chat-numeric-button-hover-background: rgba(34, 7, 241, 0.08);

  /* Text color for the numeric input value. */
  --yalo-chat-numeric-text-color: #111111;

  /* Border color for the numeric input field. */
  --yalo-chat-numeric-border-color: #dde4ec;

  /* Border radius for the numeric input field. */
  --yalo-chat-numeric-radius: 0.5rem;

  /* Padding inside the numeric input field. */
  --yalo-chat-numeric-padding: 0.25rem;

  /* Gap between the input and its buttons. */
  --yalo-chat-numeric-gap: 0.5rem;

  /* Font size for the numeric input text. */
  --yalo-chat-numeric-font-size: 0.875rem;
}
```

## Full theming example

```html
<style>
  :root {
    /* Brand colors */
    --yalo-chat-send-btn-background: #6200ee;
    --yalo-chat-send-btn-color: #ffffff;
    --yalo-chat-header-background: #6200ee;
    --yalo-chat-header-color: #ffffff;
    --yalo-chat-close-btn-color: #ffffff;

    /* Typography */
    --yalo-chat-font: 'Inter', sans-serif;
    --yalo-chat-input-font-size: 14px;

    /* Rounder corners */
    --yalo-chat-corner-radius: 16px;
    --yalo-chat-input-border-radius: 8px;

    /* Loading indicators match brand */
    --yalo-chat-spinner-color: #6200ee;
    --yalo-chat-dot-color: #6200ee;
    --yalo-chat-waveform-color: #6200ee;
  }
</style>
```
