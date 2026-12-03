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
