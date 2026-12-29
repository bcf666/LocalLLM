package com.local.llm.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.local.llm.data.entity.ConversationEntity
import com.local.llm.data.entity.MessageEntity
import com.local.llm.data.entity.ModelEntity
import com.local.llm.data.entity.ParamPresetEntity

@Database(
    entities = [ModelEntity::class, ConversationEntity::class, MessageEntity::class, ParamPresetEntity::class],
    version = 1,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun modelDao(): ModelDao
    abstract fun conversationDao(): ConversationDao
    abstract fun messageDao(): MessageDao
    abstract fun paramDao(): ParamDao

    companion object {
        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "local_llm.db")
                .fallbackToDestructiveMigration()
                .build()
    }
}
