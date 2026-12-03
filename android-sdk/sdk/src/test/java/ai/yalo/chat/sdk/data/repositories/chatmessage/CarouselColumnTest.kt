// Copyright (c) Yalochat, Inc. All rights reserved.
package ai.yalo.chat.sdk.data.repositories.chatmessage

import ai.yalo.chat.sdk.domain.models.CarouselItem
import ai.yalo.chat.sdk.domain.models.CarouselMedia
import ai.yalo.chat.sdk.domain.models.CarouselMediaType
import ai.yalo.chat.sdk.domain.models.MessageButton
import ai.yalo.chat.sdk.domain.models.MessageButtonType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CarouselColumnTest {

    @Test
    fun readsBackEverythingACarouselCarries() {
        val cards = listOf(
            CarouselItem(
                title = "Cola",
                media = CarouselMedia(CarouselMediaType.Image, "https://cdn.example.com/cola.jpg", 800, 600),
                buttons = listOf(
                    MessageButton(text = "Add to cart", type = MessageButtonType.Postback, selected = true),
                    MessageButton(text = "View", type = MessageButtonType.Link, url = "https://shop.example.com"),
                ),
            ),
            CarouselItem(
                title = "Promo",
                media = CarouselMedia(CarouselMediaType.Video, "https://cdn.example.com/promo.mp4"),
            ),
            CarouselItem(title = "Plain"),
        )

        assertEquals(cards, CarouselColumn.decode(CarouselColumn.encode(cards)))
    }

    @Test
    fun leavesTheColumnEmptyForAMessageWithNoCards() {
        assertNull(CarouselColumn.encode(emptyList()))
    }

    @Test
    fun readsAnEmptyColumnAsNoCards() {
        assertTrue(CarouselColumn.decode(null).isEmpty())
        assertTrue(CarouselColumn.decode("").isEmpty())
    }

    @Test
    fun readsSomethingThatIsNotACarouselAsNoCards() {
        assertTrue(CarouselColumn.decode("not json at all").isEmpty())
    }

    @Test
    fun readsMediaANewerVersionWroteAsNone() {
        val stored = CarouselColumn.decode(
            """[{"title":"Cola","media":{"type":"hologram","url":"x"}},{"title":"Water","media":{"type":"image"}}]""",
        )

        assertEquals(listOf(null, null), stored.map { card -> card.media })
    }
}
