package io.github.shtaigen.shoppinglist.data.network

import java.io.IOException
import java.net.HttpURLConnection.HTTP_BAD_REQUEST
import java.net.HttpURLConnection.HTTP_UNAUTHORIZED
import java.net.HttpURLConnection.HTTP_UNAVAILABLE
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.serialization.SerializationException
import retrofit2.HttpException

sealed interface ApiResult<out T> {
    data class Success<T>(val value: T) : ApiResult<T>

    data class Failure(val error: ApiError) : ApiResult<Nothing>
}

/** What the screens tell apart (ADR-012 step 2b). */
enum class ApiError {
    /** A 401 after the Authenticator gave up: the session has ended, navigation shows sign-in. */
    UNAUTHORIZED,
    BAD_REQUEST,

    /** 503: the server cannot check tokens right now (ADR-005, ADR-006). Never a sign-out. */
    UNAVAILABLE,
    NO_CONNECTION,
    OTHER,
}

/** The one place where a 503 is told apart from a 401 (ADR-012 step 2b, mutation M2). */
fun Throwable.toApiError(): ApiError =
    when (this) {
        is HttpException ->
            when (code()) {
                HTTP_UNAUTHORIZED -> ApiError.UNAUTHORIZED
                HTTP_BAD_REQUEST -> ApiError.BAD_REQUEST
                HTTP_UNAVAILABLE -> ApiError.UNAVAILABLE
                else -> ApiError.OTHER
            }
        is TokenRefreshFailedException -> ApiError.OTHER
        is IOException -> ApiError.NO_CONNECTION
        is SerializationException -> ApiError.OTHER
        else -> ApiError.OTHER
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
