package com.example.data.network

import okhttp3.Interceptor
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

class AdBlockInterceptor(
    private val adBlockEngine: AdBlockEngine
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val skipAdBlock = original.header(NetworkClient.HEADER_SKIP_ADBLOCK) != null
        val request = if (skipAdBlock) {
            original.newBuilder()
                .removeHeader(NetworkClient.HEADER_SKIP_ADBLOCK)
                .build()
        } else {
            original
        }
        val host = request.url.host

        if (!skipAdBlock && adBlockEngine.shouldBlockHost(host)) {
            adBlockEngine.recordBlock()
            return Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(HTTP_NO_CONTENT)
                .message("No Content (Blocked by Zorak AdBlock)")
                .header(HEADER_ADBLOCK_STATUS, "blocked")
                .body("".toResponseBody(null))
                .build()
        }

        return chain.proceed(request)
    }

    companion object {
        const val HTTP_NO_CONTENT = 204
        const val HEADER_ADBLOCK_STATUS = "X-Zorak-AdBlock"
    }
}
