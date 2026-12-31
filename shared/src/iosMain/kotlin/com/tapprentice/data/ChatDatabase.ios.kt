package com.tapprentice.data

import androidx.room.Room
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSUserDomainMask

@OptIn(ExperimentalForeignApi::class)
fun chatStore(): RoomChatStore {
    val folder = NSFileManager.defaultManager.URLForDirectory(NSDocumentDirectory, NSUserDomainMask, null, true, null)
    return RoomChatStore(Room.databaseBuilder<ChatDatabase>("${requireNotNull(folder?.path)}/chats.db"))
}
