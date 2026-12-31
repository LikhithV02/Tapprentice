package com.tapprentice.data

import androidx.room.ConstructedBy
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.RoomDatabaseConstructor
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "chats")
data class ChatRow(@PrimaryKey(autoGenerate = true) val id: Long = 0, val title: String, val updatedAt: Long)

@Entity(
    tableName = "messages",
    foreignKeys = [ForeignKey(ChatRow::class, parentColumns = ["id"], childColumns = ["chatId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("chatId")],
)
data class MessageRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val chatId: Long,
    val role: String,
    val text: String,
    val at: Long,
    val modelSteps: String,
    val callId: String,
    val task: String?,
    val result: String,
    /** One per line. */
    val steps: String,
    /** SavedStep as JSON. */
    val recording: String,
)

@Dao
interface ChatDao {
    @Query("SELECT * FROM chats ORDER BY updatedAt DESC")
    fun chats(): Flow<List<ChatRow>>

    @Query("SELECT * FROM messages WHERE chatId = :chatId ORDER BY id")
    fun messages(chatId: Long): Flow<List<MessageRow>>

    @Query("SELECT * FROM messages WHERE chatId = :chatId ORDER BY id")
    suspend fun history(chatId: Long): List<MessageRow>

    @Insert suspend fun insert(chat: ChatRow): Long
    @Insert suspend fun insert(message: MessageRow): Long
    @Update suspend fun update(message: MessageRow)

    @Query("UPDATE chats SET updatedAt = :at WHERE id = :chatId")
    suspend fun touch(chatId: Long, at: Long)

    @Query("DELETE FROM chats WHERE id = :chatId")
    suspend fun delete(chatId: Long)

    @Query("UPDATE messages SET task = :to WHERE task = :from")
    suspend fun changeTasks(from: String, to: String)
}

@Database(entities = [ChatRow::class, MessageRow::class], version = 1)
@ConstructedBy(ChatDatabaseConstructor::class)
abstract class ChatDatabase : RoomDatabase() {
    abstract fun dao(): ChatDao
}

@Suppress("NO_ACTUAL_FOR_EXPECT")
expect object ChatDatabaseConstructor : RoomDatabaseConstructor<ChatDatabase>
