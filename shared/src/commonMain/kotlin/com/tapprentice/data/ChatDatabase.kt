package com.tapprentice.data

import androidx.room.ColumnInfo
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
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import com.tapprentice.chat.ChatStore
import com.tapprentice.routine.RoutineStore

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
    /** RoutineCall as JSON, or empty. */
    @ColumnInfo(defaultValue = "") val routine: String,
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

@Entity(tableName = "routines")
data class RoutineRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** SavedStep as JSON. */
    val steps: String,
    val parts: String,
    val updatedAt: Long,
)

@Dao
interface RoutineDao {
    @Query("SELECT * FROM routines ORDER BY updatedAt DESC")
    fun routines(): Flow<List<RoutineRow>>

    @Upsert suspend fun save(routine: RoutineRow): Long

    @Query("DELETE FROM routines WHERE id = :id")
    suspend fun delete(id: Long)
}

@Database(entities = [ChatRow::class, MessageRow::class, RoutineRow::class], version = 3)
@ConstructedBy(ChatDatabaseConstructor::class)
abstract class ChatDatabase : RoomDatabase() {
    abstract fun dao(): ChatDao
    abstract fun routineDao(): RoutineDao
}

@Suppress("NO_ACTUAL_FOR_EXPECT")
expect object ChatDatabaseConstructor : RoomDatabaseConstructor<ChatDatabase>

private val addRoutines = object : Migration(1, 2) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("CREATE TABLE IF NOT EXISTS `routines` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `steps` TEXT NOT NULL, `parts` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL)")
    }
}

private val addRoutineCalls = object : Migration(2, 3) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE `messages` ADD COLUMN `routine` TEXT NOT NULL DEFAULT ''")
    }
}

/** Everything that is kept on the phone. */
class Storage internal constructor(builder: RoomDatabase.Builder<ChatDatabase>) {
    private val database = builder.setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).addMigrations(addRoutines, addRoutineCalls).build()
    val chats: ChatStore = RoomChatStore(database.dao())
    val routines: RoutineStore = RoomRoutineStore(database.routineDao())
}
