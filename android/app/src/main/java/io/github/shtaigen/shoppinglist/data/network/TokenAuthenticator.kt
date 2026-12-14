package io.github.shtaigen.shoppinglist.data.network

import io.github.shtaigen.shoppinglist.data.auth.TokenProvider
import io.github.shtaigen.shoppinglist.data.auth.TokenResult
import java.net.HttpURLConnection.HTTP_UNAUTHORIZED
import okhttp3.Authenticator
import okhttp3.HttpUrl
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route

/**
 * 401 handling (ADR-005, ADR-006, ADR-012 step 2b). OkHttp calls this only for a 401, on the thread
 * that runs the call (OkHttp 5.5.1 `RetryAndFollowUpInterceptor.followUpRequest`).
 *
 * The first 401 gets one retry with a forced token refresh. A second 401 on the same request (a 401
 * in its `priorResponse` chain) signs the user out, and so does a refresh that Firebase rejects for an
 * invalid user. A refresh that fails for network reasons fails the call as a network error without a
 * sign-out. Returning null hands the 401 to the caller.
 */
class TokenAuthenticator(
    private val apiBaseUrl: HttpUrl,
    private val tokens: TokenProvider,
) : Authenticator {
    override fun authenticate(route: Route?, response: Response): Request? {
        val request = response.request
        if (!request.url.isApiOrigin(apiBaseUrl)) return null
        if (hadUnauthorizedBefore(response)) {
            tokens.endExpiredSession()
            return null
        }
        return when (val result = tokens.idToken(forceRefresh = true)) {
            is TokenResult.Token -> request.withBearer(result.value)
            TokenResult.NoUser, TokenResult.InvalidUser -> {
                tokens.endExpiredSession()
                null
            }
            TokenResult.NetworkFailure -> throw TokenRefreshNetworkException()
            TokenResult.OtherFailure -> throw TokenRefreshFailedException()
        }
    }

    /** The once-only limit: this 401 answers a request that was already retried after a 401. */
    private fun hadUnauthorizedBefore(response: Response): Boolean =
        generateSequence(response.priorResponse) { it.priorResponse }.any { it.code == HTTP_UNAUTHORIZED }
}
