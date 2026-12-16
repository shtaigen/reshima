package io.github.shtaigen.shoppinglist.data.network

import java.io.IOException
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response

/** ADR-012 steps 2b and 2c-1: the error kinds the screens tell apart. */
class ApiResultTest {
    private fun http(code: Int, body: String = "") =
        HttpException(Response.error<Any>(code, body.toResponseBody("application/problem+json".toMediaType())))

    @Test
    fun `ADR-006 503 is its own error, never the 401 result`() {
        assertEquals(ApiError.UNAVAILABLE, http(503).toApiError())
    }

    @Test
    fun `ADR-005 401 400 and 500 map to their kinds`() {
        assertEquals(ApiError.UNAUTHORIZED, http(401).toApiError())
        assertEquals(ApiError.BAD_REQUEST, http(400).toApiError())
        assertEquals(ApiError.OTHER, http(500).toApiError())
    }

    @Test
    fun `ADR-005 BR-01 404 is NOT_FOUND and BR-02 403 is FORBIDDEN`() {
        assertEquals(
            ApiError.NOT_FOUND,
            http(404, """{"title":"Not Found","status":404,"detail":"Not found."}""").toApiError(),
        )
        assertEquals(
            ApiError.FORBIDDEN,
            http(403, """{"title":"Forbidden","status":403,"detail":"Access is denied."}""").toApiError(),
        )
    }

    @Test
    fun `BR-03 ADR-005 a 409 LAST_ADMIN body gives its code`() {
        val body =
            """{"title":"Conflict","status":409,"detail":"A group must keep at least one admin.","code":"LAST_ADMIN"}"""
        assertEquals(ApiError.Conflict(ConflictCodes.LAST_ADMIN), http(409, body).toApiError())
    }

    @Test
    fun `ADR-005 a 409 without a body or with a broken body has no code`() {
        assertEquals(ApiError.Conflict(null), http(409).toApiError())
        assertEquals(ApiError.Conflict(null), http(409, """{"code":""").toApiError())
        assertEquals(ApiError.Conflict(null), http(409, "<html>Conflict</html>").toApiError())
    }

    @Test
    fun `ADR-005 a 409 code that is not a JSON string, or a body that is not an object, has no code`() {
        assertEquals(ApiError.Conflict(null), http(409, """{"status":409,"code":5}""").toApiError())
        assertEquals(ApiError.Conflict(null), http(409, """{"status":409,"code":null}""").toApiError())
        assertEquals(ApiError.Conflict(null), http(409, """{"status":409,"code":{"x":1}}""").toApiError())
        assertEquals(ApiError.Conflict(null), http(409, """["LAST_ADMIN"]""").toApiError())
        assertEquals(ApiError.Conflict(null), http(409, """{"status":409}""").toApiError())
    }

    @Test
    fun `ADR-012 network failures are NO_CONNECTION, a failed token fetch is a general error`() {
        assertEquals(ApiError.NO_CONNECTION, IOException("reset").toApiError())
        assertEquals(ApiError.NO_CONNECTION, TokenRefreshNetworkException().toApiError())
        assertEquals(ApiError.OTHER, TokenRefreshFailedException().toApiError())
    }
}
