package io.github.shtaigen.shoppinglist.data.network

import io.github.shtaigen.shoppinglist.data.auth.FakeTokenProvider
import io.github.shtaigen.shoppinglist.data.auth.TokenResult
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** ADR-006 client and ADR-012 step 2b: the Firebase ID token goes only to the API origin. */
class AuthInterceptorTest {
    private lateinit var server: MockWebServer
    private val tokens = FakeTokenProvider()

    @Before
    fun setUp() {
        server = ApiTestServer.start()
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun execute(url: okhttp3.HttpUrl, apiBase: okhttp3.HttpUrl = ApiTestServer.url(server)) =
        ApiTestServer.client(apiBase, tokens).newCall(Request(url)).execute().use { it.code }

    @Test
    fun `ADR-006 a request to the API origin carries the Bearer token`() {
        server.enqueue(MockResponse())
        execute(ApiTestServer.url(server, path = "/api/groups"))
        assertEquals("Bearer t1", server.takeRequest().headers["Authorization"])
    }

    @Test
    fun `ADR-006 a request to another host carries no token`() {
        server.enqueue(MockResponse())
        execute(ApiTestServer.url(server, host = ApiTestServer.OTHER_HOST))
        assertNull(server.takeRequest().headers["Authorization"])
        assertEquals(0, tokens.cachedCalls.get())
    }

    @Test
    fun `ADR-006 a request to the API host on another port carries no token`() {
        ApiTestServer.start().use { otherPort ->
            otherPort.enqueue(MockResponse())
            execute(ApiTestServer.url(otherPort), apiBase = ApiTestServer.url(server))
            assertNull(otherPort.takeRequest().headers["Authorization"])
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `ADR-006 the API origin needs scheme, host and port all equal`() {
        val apiBase = "https://api.test/".toHttpUrl()
        assertTrue("https://api.test/api/groups".toHttpUrl().isApiOrigin(apiBase))
        assertTrue("https://api.test:443/x".toHttpUrl().isApiOrigin(apiBase))
        assertFalse("http://api.test:443/".toHttpUrl().isApiOrigin(apiBase))
        assertFalse("https://api.test:8443/".toHttpUrl().isApiOrigin(apiBase))
        assertFalse("https://other.test/".toHttpUrl().isApiOrigin(apiBase))
        assertFalse("https://sub.api.test/".toHttpUrl().isApiOrigin(apiBase))
    }

    @Test
    fun `ADR-012 without a signed-in user the request goes without a header`() {
        tokens.cached = TokenResult.NoUser
        server.enqueue(MockResponse())
        execute(ApiTestServer.url(server))
        assertNull(server.takeRequest().headers["Authorization"])
    }

    @Test
    fun `ADR-012 a token failure for network reasons is a network error without a sign-out`() {
        tokens.cached = TokenResult.NetworkFailure
        val error = assertThrows(TokenRefreshNetworkException::class.java) { execute(ApiTestServer.url(server)) }
        assertEquals(ApiError.NO_CONNECTION, error.toApiError())
        assertEquals(0, tokens.expiredSessionEnds.get())
        assertEquals(0, server.requestCount)
    }
}
