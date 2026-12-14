package io.github.shtaigen.shoppinglist.data.network

import java.io.IOException
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response

/** ADR-012 step 2b: the error kinds the screens tell apart. */
class ApiResultTest {
    private fun http(code: Int) = HttpException(Response.error<Any>(code, "".toResponseBody()))

    @Test
    fun `ADR-006 503 is its own error, never the 401 result`() {
        assertEquals(ApiError.UNAVAILABLE, http(503).toApiError())
    }

    @Test
    fun `ADR-005 401 400 and 500 map to their kinds`() {
        assertEquals(ApiError.UNAUTHORIZED, http(401).toApiError())
        assertEquals(ApiError.BAD_REQUEST, http(400).toApiError())
        assertEquals(ApiError.OTHER, http(500).toApiError())
        assertEquals(ApiError.OTHER, http(404).toApiError())
    }

    @Test
    fun `ADR-012 network failures are NO_CONNECTION, a failed token fetch is a general error`() {
        assertEquals(ApiError.NO_CONNECTION, IOException("reset").toApiError())
        assertEquals(ApiError.NO_CONNECTION, TokenRefreshNetworkException().toApiError())
        assertEquals(ApiError.OTHER, TokenRefreshFailedException().toApiError())
    }
}
