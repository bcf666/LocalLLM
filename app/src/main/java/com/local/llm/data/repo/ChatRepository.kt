package com.local.llm.data.repo

import com.local.llm.data.db.ConversationDao
import com.local.llm.data.db.MessageDao
import com.local.llm.data.entity.ConversationEntity
import com.local.llm.data.entity.MessageEntity
import kotlinx.coroutines.flow.Flow
import java.util.UUID

class ChatRepository(
    private val conversations: ConversationDao,
    private val messages: MessageDao
) {
    fun observeConversations(): Flow<List<ConversationEntity>> = conversations.observeAll()
    fun observeMessages(conversationId: String): Flow<List<MessageEntity>> =
        messages.observe(conversationId)

    suspend fun createConversation(
        title: String = "新对话",
        modelPath: String? = null
    ): ConversationEntity {
        val entity = ConversationEntity(
            id = UUID.randomUUID().toString(),
            title = title,
            modelPath = modelPath
        )
        conversations.upsert(entity)
        return entity
    }

    suspend fun getConversation(id: String): ConversationEntity? = conversations.get(id)

    suspend fun ensureConversation(id: String?): ConversationEntity =
        if (id != null) conversations.get(id) ?: createConversation() else createConversation()

    suspend fun renameConversation(id: String, title: String) =
        conversations.rename(id, title.trim().ifEmpty { "新对话" })

    suspend fun deleteConversation(id: String) {
        messages.deleteByConversation(id)
        conversations.delete(id)
    }

    suspend fun touchConversation(id: String) = conversations.touch(id)

    suspend fun insertMessage(
        conversationId: String,
        role: String,
        content: String,
        tokenEstimate: Int = 0
    ): MessageEntity {
        val entity = MessageEntity(
            conversationId = conversationId,
            role = role,
            content = content,
            tokenEstimate = tokenEstimate
        )
        messages.insert(entity)
        conversations.touch(conversationId)
        return entity
    }

    suspend fun deleteMessage(message: MessageEntity) = messages.delete(message)

    suspend fun getMessages(conversationId: String): List<MessageEntity> =
        messages.get(conversationId)

    suspend fun removeLastAssistant(conversationId: String) {
        val list = messages.get(conversationId)
        val last = list.lastOrNull { it.role == "assistant" }
        if (last != null) messages.delete(last)
    }
}
