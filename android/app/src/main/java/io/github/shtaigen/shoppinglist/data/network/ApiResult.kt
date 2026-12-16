package io.github.shtaigen.shoppinglist.data.network

import java.io.IOException
import java.net.HttpURLConnection.HTTP_BAD_REQUEST
import java.net.HttpURLConnection.HTTP_CONFLICT
import java.net.HttpURLConnection.HTTP_FORBIDDEN
import java.net.HttpURLConnection.HTTP_NOT_FOUND
import java.net.HttpURLConnection.HTTP_UNAUTHORIZED
import java.net.HttpURLConnection.HTTP_UNAVAILABLE
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import retrofit2.HttpException

sealed interface ApiResult<out T> {
    data class Success<T>(val value: T) : ApiResult<T>

    data class Failure(val error: ApiError) : ApiResult<Nothing>
}

/**
 * What the screens tell apart (ADR-012 steps 2b and 2c-1). The objects keep upper-case names, so the
 * step 2b call sites read as before.
 */
sealed interface ApiError {
    /** A 401 after the Authenticator gave up: the session has ended, navigation shows sign-in. */
    data object UNAUTHORIZED : ApiError

    data object BAD_REQUEST : ApiError

    /** 403: the caller's group role does not allow the operation (BR-02). */
    data object FORBIDDEN : ApiError

    /** 404: not a member (any more), or no such group (BR-01). */
    data object NOT_FOUND : ApiError

    /**
     * 409 with the Problem Details extension member `code` (ADR-005), or null when the body is missing,
     * is not JSON, or has no string `code`.
     */
    data class Conflict(val code: String?) : ApiError

    /** 503: the server cannot check tokens right now (ADR-005, ADR-006). Never a sign-out. */
    data object UNAVAILABLE : ApiError

    data object NO_CONNECTION : ApiError

    data object OTHER : ApiError
}

/** The 409 codes the client knows (ADR-005). */
object ConflictCodes {
    /** BR-03: a group must keep at least one ADMIN. */
    const val LAST_ADMIN = "LAST_ADMIN"
}

/** The one place where HTTP errors are mapped and a 503 is told apart from a 401 (ADR-012 step 2b, mutation M2). */
fun Throwable.toApiError(): ApiError =
    when (this) {
        is HttpException ->
            when (code()) {
                HTTP_UNAUTHORIZED -> ApiError.UNAUTHORIZED
                HTTP_BAD_REQUEST -> ApiError.BAD_REQUEST
                HTTP_FORBIDDEN -> ApiError.FORBIDDEN
                HTTP_NOT_FOUND -> ApiError.NOT_FOUND
                HTTP_CONFLICT -> ApiError.Conflict(conflictCode())
                HTTP_UNAVAILABLE -> ApiError.UNAVAILABLE
                else -> ApiError.OTHER
            }
        is TokenRefreshFailedException -> ApiError.OTHER
        is IOException -> ApiError.NO_CONNECTION
        is SerializationException -> ApiError.OTHER
        else -> ApiError.OTHER
    }

/**
 * The `code` member of a 409 Problem Details body (ADR-005), read only here and only once: Retrofit
 * 3.0.0 has already buffered the error body in memory (`OkHttpCall.parseResponse`), and OkHttp's
 * `ResponseBody.string()` consumes and closes it. The body is never logged (NFR-02).
 */
private fun HttpException.conflictCode(): String? =
    try {
        val text = response()?.errorBody()?.string()
        val code = (text?.let { Json.parseToJsonElement(it) } as? JsonObject)?.get("code") as? JsonPrimitive
        code?.takeIf { it.isString }?.content
    } catch (e: SerializationException) {
        null
    } catch (e: IOException) {
        null
    }

/** Runs a Retrofit call; a failure becomes [ApiResult.Failure]. Cancellation is never swallowed. */
suspend fun <T> apiCall(block: suspend () -> T): ApiResult<T> =
    try {
        ApiResult.Success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: HttpException) {
        ApiResult.Failure(e.toApiError())
    } catch (e: IOException) {
        ApiResult.Failure(e.toApiError())
    } catch (e: SerializationException) {
        ApiResult.Failure(e.toApiError())
    }
