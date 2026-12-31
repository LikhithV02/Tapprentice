package com.tapprentice.data

import android.content.Context
import androidx.room.Room

fun chatStore(context: Context) = RoomChatStore(Room.databaseBuilder<ChatDatabase>(context, "chats.db"))
