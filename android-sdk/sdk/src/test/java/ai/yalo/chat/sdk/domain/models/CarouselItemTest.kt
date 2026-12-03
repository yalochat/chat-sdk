// Copyright (c) Yalochat, Inc. All rights reserved.
package ai.yalo.chat.sdk.domain.models

import org.junit.Assert.assertEquals
import org.junit.Test

class CarouselItemTest {

    @Test
    fun drawsEveryCardAtTheShapeOfTheFirstOneThatSaysIt() {
        val cards = listOf(
            CarouselItem(title = "No media"),
            CarouselItem(media = CarouselMedia(CarouselMediaType.Image, "a", widthPixels = 1_280)),
            CarouselItem(media = CarouselMedia(CarouselMediaType.Video, "b", widthPixels = 1_280, heightPixels = 720)),
            CarouselItem(media = CarouselMedia(CarouselMediaType.Image, "c", widthPixels = 800, heightPixels = 800)),
        )

        assertEquals(1_280f / 720f, cards.mediaAspectRatio, 0.001f)
    }

    @Test
    fun drawsCardsSquareWhenNoneSaysItsShape() {
        val cards = listOf(CarouselItem(media = CarouselMedia(CarouselMediaType.Image, "a", 0, 600)))

        assertEquals(1f, cards.mediaAspectRatio, 0.001f)
        assertEquals(1f, emptyList<CarouselItem>().mediaAspectRatio, 0.001f)
    }

    @Test
    fun readsAMediaTypeThisSdkDoesNotKnowAsNone() {
        assertEquals(CarouselMediaType.Video, CarouselMediaType.of("video"))
        assertEquals(null, CarouselMediaType.of("hologram"))
    }

    @Test
    fun drawsACarouselOnlyWhenEveryCardHasMedia() {
        val withMedia = CarouselItem(media = CarouselMedia(CarouselMediaType.Image, "a"))

        assertEquals(true, listOf(withMedia, withMedia).isDrawable)
        assertEquals(false, listOf(withMedia, CarouselItem(title = "No media")).isDrawable)
        assertEquals(false, emptyList<CarouselItem>().isDrawable)
    }

    @Test
    fun cutsTextLongerThanItsLimitWithAnEllipsis() {
        assertEquals("short", "short".limitedTo(5))
        assertEquals("shor\u2026", "shorter".limitedTo(5))
    }
}
