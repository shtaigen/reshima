package io.github.shtaigen.shoppinglist.data.network

import io.github.shtaigen.shoppinglist.data.auth.FakeTokenProvider
import io.github.shtaigen.shoppinglist.data.auth.TokenResult
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Headers.Companion.headersOf
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test

/** ADR-005, ADR-006, ADR-012 step 2b: one forced refresh after a 401, then a sign-out; 503 never signs out. */
class TokenAuthenticatorTest {
    private lateinit var server: MockWebServer
    private val tokens = FakeTokenProvider()

    // The backend's 401 (ADR-005): Problem Details with `WWW-Authenticate: Bearer`.
    private fun unauthorized() = MockResponse(code = 401, headers = headersOf("WWW-Authenticate", "Bearer"))

    @Before
    fun setUp() {
        server = ApiTestServer.start()
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun execute(): Int {
        val apiBase = ApiTestServer.url(server)
        val request = Request(apiBase.resolve("api/groups")!!)
        return ApiTestServer.client(apiBase, tokens).newCall(request).execute().use { it.code }
    }

    @Test
    fun `ADR-006 a 401 gets one forced refresh and the retry succeeds`() {
        server.enqueue(unauthorized())
        server.enqueue(MockResponse(body = "[]"))
        assertEquals(200, execute())
        assertEquals(2, server.requestCount)
        assertEquals("Bearer t1", server.takeRequest().headers["Authorization"])
        assertEquals("Bearer t2", server.takeRequest().headers["Authorization"])
        assertEquals(1, tokens.refreshCalls.get())
        assertEquals(0, tokens.expiredSessionEnds.get())
    }

    @Test
    fun `ADR-006 a second 401 signs out exactly once and does not loop`() {
        // Every request gets a 401, so a missing once-only limit shows up as more requests.
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = unauthorized()
            }
        assertEquals(401, execute())
        assertEquals(2, server.requestCount)
        assertEquals(1, tokens.refreshCalls.get())
        assertEquals(1, tokens.expiredSessionEnds.get())
    }

    @Test
    fun `ADR-006 a 503 is returned as it is, with no refresh and no sign-out`() {
        server.enqueue(MockResponse(code = 503))
        assertEquals(503, execute())
        assertEquals(1, server.requestCount)
        assertEquals(0, tokens.refreshCalls.get())
        assertEquals(0, tokens.expiredSessionEnds.get())
    }

    @Test
    fun `ADR-012 a forced refresh that fails for network reasons is a network error, not a sign-out`() {
        tokens.refreshed = TokenResult.NetworkFailure
        server.enqueue(unauthorized())
        val error = assertThrows(TokenRefreshNetworkException::class.java) { execute() }
        assertEquals(ApiError.NO_CONNECTION, error.toApiError())
        assertEquals(1, server.requestCount)
        assertEquals(0, tokens.expiredSessionEnds.get())
    }

    @Test
    fun `ADR-012 a forced refresh rejected for an invalid user signs out`() {
        tokens.refreshed = TokenResult.InvalidUser
        server.enqueue(unauthorized())
        assertEquals(401, execute())
        assertEquals(1, server.requestCount)
        assertEquals(1, tokens.expiredSessionEnds.get())
    }

    @Test
    fun `ADR-012 a forced refresh that fails for another reason is a general error, not a sign-out`() {
        tokens.refreshed = TokenResult.OtherFailure
        server.enqueue(unauthorized())
        val error = assertThrows(TokenRefreshFailedException::class.java) { execute() }
        assertEquals(ApiError.OTHER, error.toApiError())
        assertEquals(0, tokens.expiredSessionEnds.get())
    }
}
