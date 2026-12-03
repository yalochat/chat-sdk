// Copyright (c) Yalochat, Inc. All rights reserved.
package ai.yalo.chat.sdk.data.repositories.chatmessage

import ai.yalo.chat.sdk.domain.models.CarouselItem
import ai.yalo.chat.sdk.domain.models.ChatMessage
import ai.yalo.chat.sdk.domain.models.FeedbackRating
import ai.yalo.chat.sdk.domain.models.MessageButton

/**
 * Stands in for storage so a test can say what it does without a database.
 *
 * Set [failure] to make every call come back failed, which is how a test asks
 * what the screen does when storage is broken.
 */
internal class FakeChatMessageRepository(
    var failure: Throwable? = null,
) : ChatMessageRepository {

    private val stored = mutableListOf<ChatMessage>()

    /** The sessions a caller asked to be forgotten, newest last. */
    val deletedSessions: MutableList<String> = mutableListOf()

    override suspend fun insert(message: ChatMessage): Result<ChatMessage> {
        failure?.let { error -> return Result.failure(error) }
        val alreadyStored = message.wiId?.let { wiId -> stored.firstOrNull { it.wiId == wiId } }
        if (alreadyStored != null) {
            return Result.success(alreadyStored)
        }
        val withId = message.copy(id = stored.size + 1L)
        stored.add(withId)
        return Result.success(withId)
    }

    override suspend fun messages(limit: Int): Result<List<ChatMessage>> {
        failure?.let { error -> return Result.failure(error) }
        return Result.success(stored.asReversed().take(limit))
    }

    override suspend fun updateFeedback(id: Long, feedback: FeedbackRating?): Result<Unit> {
        failure?.let { error -> return Result.failure(error) }
        val index = stored.indexOfFirst { message -> message.id == id }
        if (index >= 0) {
            stored[index] = stored[index].copy(feedback = feedback)
        }
        return Result.success(Unit)
    }

    override suspend fun updateButtons(id: Long, buttons: List<MessageButton>): Result<Unit> {
        failure?.let { error -> return Result.failure(error) }
        val index = stored.indexOfFirst { message -> message.id == id }
        if (index >= 0) {
            stored[index] = stored[index].copy(buttons = buttons)
        }
        return Result.success(Unit)
    }

    override suspend fun updateCarousel(id: Long, carousel: List<CarouselItem>): Result<Unit> {
        failure?.let { error -> return Result.failure(error) }
        val index = stored.indexOfFirst { message -> message.id == id }
        if (index >= 0) {
            stored[index] = stored[index].copy(carousel = carousel)
        }
        return Result.success(Unit)
    }

    override suspend fun deleteAll(): Result<Unit> {
        failure?.let { error -> return Result.failure(error) }
        stored.clear()
        return Result.success(Unit)
    }

    override suspend fun deleteSessions(sessionIds: List<String>): Result<Unit> {
        failure?.let { error -> return Result.failure(error) }
        deletedSessions.addAll(sessionIds)
        return Result.success(Unit)
    }
}
