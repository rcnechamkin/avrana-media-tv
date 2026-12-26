package com.github.damontecres.wholphin.services

import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody

/**
 * An [OkHttpClient] that never uses the network: [answer] is given for every request, which are kept in [requests]
 */
class FakeHttp(
    var answer: (Request) -> FakeAnswer,
) {
    val requests = mutableListOf<String>()

    val client: OkHttpClient =
        OkHttpClient
            .Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                requests += request.url.toString()
                val answer = answer(request)
                Response
                    .Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(answer.code)
                    .message("")
                    .headers(answer.headers)
                    .body(answer.body)
                    .build()
            }.build()
}

class FakeAnswer(
    val code: Int,
    val body: ResponseBody,
    val headers: Headers = Headers.Builder().build(),
)
