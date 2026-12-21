package dev.inaki.app.ui.chat

import dev.inaki.core.api.InakiApi
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.IOException

/** An API whose requests never leave the test: each one takes the next of [answers] (none left: no network). */
class CannedServer {
    val answers = ArrayDeque<Pair<Int, String>>()
    val requests = mutableListOf<Request>()

    val api = InakiApi(
        "https://a/".toHttpUrl(),
        OkHttpClient.Builder().addInterceptor(
            Interceptor { chain ->
                requests += chain.request()
                val (status, body) = answers.removeFirstOrNull() ?: throw IOException("offline")
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(status).message("x")
                    .body(body.toResponseBody()).build()
            },
        ).build(),
    ) { "tok" }
}
