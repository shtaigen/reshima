package io.github.shtaigen.shoppinglist.data.me

import io.github.shtaigen.shoppinglist.data.auth.FakeTokenProvider
import io.github.shtaigen.shoppinglist.data.network.ApiResult
import io.github.shtaigen.shoppinglist.data.network.ApiTestServer
import io.github.shtaigen.shoppinglist.data.network.NetworkModule
import io.github.shtaigen.shoppinglist.data.network.apiRetrofit
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Headers.Companion.headersOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/** ADR-006 `GET /api/me`: only `id` is read (NFR-02: the email is not kept). */
class MeRepositoryTest {
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = ApiTestServer.start()
    }

    @After
    fun tearDown() {
        server.close()
    }

    @Test
    fun `ADR-006 NFR-02 the id is read, email and displayName are ignored`() =
        runTest {
            server.enqueue(
                MockResponse(
                    code = 200,
                    headers = headersOf("Content-Type", "application/json"),
                    body = """{"id":42,"email":"alice@example.com","displayName":"Alice","future":true}""",
                ),
            )
            val apiBase = ApiTestServer.url(server)
            val client = ApiTestServer.client(apiBase, FakeTokenProvider())
            val retrofit = apiRetrofit(apiBase, client, NetworkModule.provideJson())
            assertEquals(ApiResult.Success(42L), NetworkMeRepository(retrofit.create(MeApi::class.java)).myId())
            val request = server.takeRequest()
            assertEquals("GET", request.method)
            assertEquals("/api/me", request.target)
        }
}
