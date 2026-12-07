// Copyright (c) Yalochat, Inc. All rights reserved.
package ai.yalo.chat.sdk.domain.models

/** One card of a carousel message: its media, its title and its own buttons. */
internal data class CarouselItem(
    val title: String = "",
    val media: CarouselMedia? = null,
    val buttons: List<MessageButton> = emptyList(),
)

/**
 * The picture or video at the top of a carousel card, an address to download
 * from. [widthPixels] and [heightPixels] are null when the channel did not say.
 */
internal data class CarouselMedia(
    val type: CarouselMediaType,
    val url: String,
    val widthPixels: Int? = null,
    val heightPixels: Int? = null,
)

internal enum class CarouselMediaType(val wireName: String) {
    Image("image"),
    Video("video"),
    ;

    companion object {
        /** What [wireName] means, or nothing when it is one this SDK does not know. */
        fun of(wireName: String): CarouselMediaType? = entries.firstOrNull { type -> type.wireName == wireName }
    }
}

/**
 * How wide every card's media is drawn against its height, taken from the
 * first card that says both, so the cards line up. Square when none does.
 */
internal val List<CarouselItem>.mediaAspectRatio: Float
    get() {
        for (item in this) {
            val width = item.media?.widthPixels ?: 0
            val height = item.media?.heightPixels ?: 0
            if (width > 0 && height > 0) {
                return width.toFloat() / height
            }
        }
        return 1f
    }

/**
 * Whether the carousel can be drawn: it has cards and every one of them has
 * media. Cards are built around their media, so a carousel missing any is
 * shown as a message the SDK cannot draw instead.
 */
internal val List<CarouselItem>.isDrawable: Boolean
    get() = isNotEmpty() && all { item -> item.media != null }

/**
 * How much of each card is drawn, the same limits WhatsApp sets on its
 * interactive media carousels, so the cards keep a steady height. Text and
 * buttons past them are cut when drawn; what is stored stays whole. The number
 * of cards has no limit, since the channel decides how many there are.
 */
internal object CarouselLimits {
    const val MAX_BUTTONS: Int = 2
    const val MAX_TITLE_CHARACTERS: Int = 160
    const val MAX_TITLE_LINES: Int = 3
    const val MAX_BUTTON_CHARACTERS: Int = 20
    const val MAX_BODY_CHARACTERS: Int = 1024
}

/** This text cut to at most [max] characters, ending in an ellipsis when cut. */
internal fun String.limitedTo(max: Int): String =
    if (length <= max) {
        this
    } else {
        take(max - 1) + "\u2026"
    }
