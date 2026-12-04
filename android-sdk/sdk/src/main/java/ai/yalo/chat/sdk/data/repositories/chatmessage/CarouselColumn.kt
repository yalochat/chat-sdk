// Copyright (c) Yalochat, Inc. All rights reserved.
package ai.yalo.chat.sdk.data.repositories.chatmessage

import ai.yalo.chat.sdk.domain.models.CarouselItem
import ai.yalo.chat.sdk.domain.models.CarouselMedia
import ai.yalo.chat.sdk.domain.models.CarouselMediaType
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Says what a carousel's cards look like in one database column.
 *
 * Anything that does not read back as a list of cards reads as none, so a
 * row written by a newer version still shows as a message.
 */
internal object CarouselColumn {

    private const val TITLE = "title"
    private const val MEDIA = "media"
    private const val BUTTONS = "buttons"
    private const val TYPE = "type"
    private const val URL = "url"
    private const val WIDTH = "widthPixels"
    private const val HEIGHT = "heightPixels"

    /** Null for a message with no cards, so the column stays empty. */
    fun encode(items: List<CarouselItem>): String? {
        if (items.isEmpty()) {
            return null
        }
        val array = JSONArray()
        items.forEach { item ->
            array.put(
                JSONObject()
                    .put(TITLE, item.title)
                    .put(MEDIA, item.media?.let(::mediaFieldsOf))
                    .put(BUTTONS, MessageButtonsColumn.encode(item.buttons)),
            )
        }
        return array.toString()
    }

    fun decode(stored: String?): List<CarouselItem> {
        if (stored.isNullOrEmpty()) {
            return emptyList()
        }
        return try {
            val array = JSONArray(stored)
            (0 until array.length()).mapNotNull { index ->
                array.optJSONObject(index)?.let(::itemOf)
            }
        } catch (error: JSONException) {
            emptyList()
        }
    }

    private fun mediaFieldsOf(media: CarouselMedia): JSONObject = JSONObject()
        .put(TYPE, media.type.wireName)
        .put(URL, media.url)
        .put(WIDTH, media.widthPixels)
        .put(HEIGHT, media.heightPixels)

    private fun itemOf(stored: JSONObject): CarouselItem = CarouselItem(
        title = stored.optString(TITLE),
        media = stored.optJSONObject(MEDIA)?.let(::mediaOf),
        buttons = MessageButtonsColumn.decode(stored.optString(BUTTONS).takeIf { buttons -> buttons.isNotEmpty() }),
    )

    private fun mediaOf(stored: JSONObject): CarouselMedia? {
        val type = CarouselMediaType.of(stored.optString(TYPE)) ?: return null
        val url = stored.optString(URL)
        if (url.isEmpty()) {
            return null
        }
        return CarouselMedia(
            type = type,
            url = url,
            widthPixels = stored.optInt(WIDTH).takeIf { stored.has(WIDTH) },
            heightPixels = stored.optInt(HEIGHT).takeIf { stored.has(HEIGHT) },
        )
    }
}
