// Copyright (c) Yalochat, Inc. All rights reserved.
package ai.yalo.chat.sdk.data.repositories.chatmessage

import ai.yalo.chat.sdk.data.datasources.chatmessage.ChatMessageDatabaseDataSource
import ai.yalo.chat.sdk.domain.models.CarouselItem
import ai.yalo.chat.sdk.domain.models.ChatMessage
import ai.yalo.chat.sdk.domain.models.FeedbackRating
import ai.yalo.chat.sdk.domain.models.MessageButton
import ai.yalo.chat.sdk.domain.models.MessageRole
import ai.yalo.chat.sdk.domain.models.MessageStatus
import ai.yalo.chat.sdk.domain.models.MessageType
import android.content.ContentValues
import android.database.Cursor
import android.database.SQLException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Keeps a conversation's messages in the shared [ChatMessageDatabaseDataSource].
 *
 * Only [SQLException] is caught. Anything else, a cancelled coroutine most of
 * all, is left to travel up.
 */
internal class ChatMessageRepositoryLocal(
    private val database: ChatMessageDatabaseDataSource,
    private val sessionId: String,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ChatMessageRepository {

    override suspend fun insert(message: ChatMessage): Result<ChatMessage> = withContext(dispatcher) {
        try {
            Result.success(store(message))
        } catch (error: SQLException) {
            Result.failure(error)
        }
    }

    override suspend fun messages(limit: Int): Result<List<ChatMessage>> = withContext(dispatcher) {
        try {
            Result.success(read(limit))
        } catch (error: SQLException) {
            Result.failure(error)
        }
    }

    override suspend fun updateFeedback(id: Long, feedback: FeedbackRating?): Result<Unit> =
        update(id, ChatMessageDatabaseDataSource.COLUMN_FEEDBACK, feedback?.wireName)

    override suspend fun updateButtons(id: Long, buttons: List<MessageButton>): Result<Unit> =
        update(id, ChatMessageDatabaseDataSource.COLUMN_BUTTONS, MessageButtonsColumn.encode(buttons))

    override suspend fun updateCarousel(id: Long, carousel: List<CarouselItem>): Result<Unit> =
        update(id, ChatMessageDatabaseDataSource.COLUMN_CAROUSEL, CarouselColumn.encode(carousel))

    override suspend fun deleteAll(): Result<Unit> = withContext(dispatcher) {
        try {
            database.writableDatabase.delete(ChatMessageDatabaseDataSource.MESSAGE_TABLE, null, null)
            Result.success(Unit)
        } catch (error: SQLException) {
            Result.failure(error)
        }
    }

    override suspend fun deleteSessions(sessionIds: List<String>): Result<Unit> = withContext(dispatcher) {
        try {
            // SQLite takes at most 999 bound values in one statement.
            for (batch in sessionIds.chunked(DELETE_BATCH)) {
                database.writableDatabase.delete(
                    ChatMessageDatabaseDataSource.MESSAGE_TABLE,
                    "${ChatMessageDatabaseDataSource.COLUMN_SESSION_ID} IN (${batch.placeholders()})",
                    batch.toTypedArray(),
                )
            }
            Result.success(Unit)
        } catch (error: SQLException) {
            Result.failure(error)
        }
    }

    private suspend fun update(id: Long, column: String, value: String?): Result<Unit> = withContext(dispatcher) {
        try {
            val values = ContentValues().apply {
                put(column, value)
            }
            database.writableDatabase.update(
                ChatMessageDatabaseDataSource.MESSAGE_TABLE,
                values,
                "${ChatMessageDatabaseDataSource.COLUMN_SESSION_ID} = ? AND ${ChatMessageDatabaseDataSource.COLUMN_ID} = ?",
                arrayOf(sessionId, id.toString()),
            )
            Result.success(Unit)
        } catch (error: SQLException) {
            Result.failure(error)
        }
    }

    private fun List<String>.placeholders(): String = joinToString(separator = ",") { "?" }

    private fun store(message: ChatMessage): ChatMessage {
        val alreadyStored = message.wiId?.let { wiId -> findByWiId(wiId) }
        if (alreadyStored != null) {
            return alreadyStored
        }
        val values = ContentValues().apply {
            put(ChatMessageDatabaseDataSource.COLUMN_SESSION_ID, sessionId)
            put(ChatMessageDatabaseDataSource.COLUMN_WI_ID, message.wiId)
            put(ChatMessageDatabaseDataSource.COLUMN_ROLE, message.role.wireName)
            put(ChatMessageDatabaseDataSource.COLUMN_CONTENT, message.content)
            put(ChatMessageDatabaseDataSource.COLUMN_TYPE, message.type.wireName)
            put(ChatMessageDatabaseDataSource.COLUMN_STATUS, message.status.wireName)
            put(ChatMessageDatabaseDataSource.COLUMN_TIMESTAMP, message.timestamp)
            put(ChatMessageDatabaseDataSource.COLUMN_HEADER, message.header)
            put(ChatMessageDatabaseDataSource.COLUMN_FOOTER, message.footer)
            put(ChatMessageDatabaseDataSource.COLUMN_BUTTONS, MessageButtonsColumn.encode(message.buttons))
            put(ChatMessageDatabaseDataSource.COLUMN_VOICE, VoiceNoteColumn.encode(message.voice))
            put(ChatMessageDatabaseDataSource.COLUMN_IMAGE, ImageAttachmentColumn.encode(message.image))
            put(ChatMessageDatabaseDataSource.COLUMN_FEEDBACK, message.feedback?.wireName)
            put(ChatMessageDatabaseDataSource.COLUMN_VIDEO, VideoAttachmentColumn.encode(message.video))
            put(ChatMessageDatabaseDataSource.COLUMN_CAROUSEL, CarouselColumn.encode(message.carousel))
        }
        val id = database.writableDatabase.insertOrThrow(ChatMessageDatabaseDataSource.MESSAGE_TABLE, null, values)
        return message.copy(id = id)
    }

    private fun read(limit: Int): List<ChatMessage> =
        database.readableDatabase.query(
            ChatMessageDatabaseDataSource.MESSAGE_TABLE,
            null,
            "${ChatMessageDatabaseDataSource.COLUMN_SESSION_ID} = ?",
            arrayOf(sessionId),
            null,
            null,
            "${ChatMessageDatabaseDataSource.COLUMN_ID} DESC",
            limit.toString(),
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(cursor.toChatMessage())
                }
            }
        }

    private fun findByWiId(wiId: String): ChatMessage? =
        database.readableDatabase.query(
            ChatMessageDatabaseDataSource.MESSAGE_TABLE,
            null,
            "${ChatMessageDatabaseDataSource.COLUMN_SESSION_ID} = ? AND ${ChatMessageDatabaseDataSource.COLUMN_WI_ID} = ?",
            arrayOf(sessionId, wiId),
            null,
            null,
            null,
            "1",
        ).use { cursor ->
            if (cursor.moveToFirst()) {
                cursor.toChatMessage()
            } else {
                null
            }
        }

    private fun Cursor.toChatMessage(): ChatMessage = ChatMessage(
        role = MessageRole.of(text(ChatMessageDatabaseDataSource.COLUMN_ROLE)),
        type = MessageType.of(text(ChatMessageDatabaseDataSource.COLUMN_TYPE)),
        timestamp = getLong(getColumnIndexOrThrow(ChatMessageDatabaseDataSource.COLUMN_TIMESTAMP)),
        id = getLong(getColumnIndexOrThrow(ChatMessageDatabaseDataSource.COLUMN_ID)),
        wiId = optionalText(ChatMessageDatabaseDataSource.COLUMN_WI_ID),
        content = text(ChatMessageDatabaseDataSource.COLUMN_CONTENT),
        status = MessageStatus.of(text(ChatMessageDatabaseDataSource.COLUMN_STATUS)),
        header = optionalText(ChatMessageDatabaseDataSource.COLUMN_HEADER),
        footer = optionalText(ChatMessageDatabaseDataSource.COLUMN_FOOTER),
        buttons = MessageButtonsColumn.decode(optionalText(ChatMessageDatabaseDataSource.COLUMN_BUTTONS)),
        voice = VoiceNoteColumn.decode(optionalText(ChatMessageDatabaseDataSource.COLUMN_VOICE)),
        image = ImageAttachmentColumn.decode(optionalText(ChatMessageDatabaseDataSource.COLUMN_IMAGE)),
        feedback = FeedbackRating.of(optionalText(ChatMessageDatabaseDataSource.COLUMN_FEEDBACK)),
        video = VideoAttachmentColumn.decode(optionalText(ChatMessageDatabaseDataSource.COLUMN_VIDEO)),
        carousel = CarouselColumn.decode(optionalText(ChatMessageDatabaseDataSource.COLUMN_CAROUSEL)),
    )

    private fun Cursor.text(column: String): String = getString(getColumnIndexOrThrow(column))

    private fun Cursor.optionalText(column: String): String? {
        val index = getColumnIndexOrThrow(column)
        return if (isNull(index)) {
            null
        } else {
            getString(index)
        }
    }

    private companion object {

        private const val DELETE_BATCH = 900
    }
}
