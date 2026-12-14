package io.github.shtaigen.shoppinglist.data.network

import io.github.shtaigen.shoppinglist.data.auth.TokenProvider
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import mockwebserver3.MockWebServer
import okhttp3.HttpUrl
import okhttp3.OkHttpClient

/**
 * A MockWebServer on the loopback address, reached under the host names `api.test` and `other.test`
 * through a test DNS, so the host check can be tested against one server.
 */
object ApiTestServer {
    const val API_HOST = "api.test"
    const val OTHER_HOST = "other.test"

    fun start(): MockWebServer = MockWebServer().apply { start(InetAddress.getLoopbackAddress(), 0) }

    fun url(server: MockWebServer, host: String = API_HOST, path: String = "/"): HttpUrl =
        HttpUrl.Builder().scheme("http").host(host).port(server.port).encodedPath(path).build()

    /** The production client (`apiClient`) with a test DNS and short timeouts. */
    fun client(apiBaseUrl: HttpUrl, tokens: TokenProvider): OkHttpClient =
        apiClient(
            OkHttpClient.Builder()
                .dns { listOf(InetAddress.getLoopbackAddress()) }
                .readTimeout(5, TimeUnit.SECONDS),
            apiBaseUrl,
            tokens,
        )
}
