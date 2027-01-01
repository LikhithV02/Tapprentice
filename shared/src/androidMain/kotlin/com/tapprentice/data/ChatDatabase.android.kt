package com.tapprentice.data

import android.content.Context
import androidx.room.Room

fun openStorage(context: Context) = Storage(Room.databaseBuilder<ChatDatabase>(context, "chats.db"))
