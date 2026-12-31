package com.tapprentice

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import java.util.concurrent.TimeUnit

/** A step of the agent must answer quickly or be given up. A chat reply may take minutes, as long as words keep coming. */
fun geminiHttp(longReplies: Boolean) = HttpClient(OkHttp) {
    engine {
        config {
            connectTimeout(5, TimeUnit.SECONDS)
            readTimeout(if (longReplies) 60 else 20, TimeUnit.SECONDS)
            callTimeout(if (longReplies) 0 else 25, TimeUnit.SECONDS)
            retryOnConnectionFailure(true)
        }
    }
}
