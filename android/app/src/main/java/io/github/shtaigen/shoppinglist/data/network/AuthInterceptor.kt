package io.github.shtaigen.shoppinglist.data.network

import io.github.shtaigen.shoppinglist.data.auth.TokenProvider
import io.github.shtaigen.shoppinglist.data.auth.TokenResult
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response

/**
 * True only when scheme, host and port all equal those of [apiBaseUrl]: the Firebase ID token goes to
 * our backend and nowhere else (ADR-006 client, ADR-012 step 2b).
 */
fun HttpUrl.isApiOrigin(apiBaseUrl: HttpUrl): Boolean =
    scheme == apiBaseUrl.scheme && host == apiBaseUrl.host && port == apiBaseUrl.port

/** Bearer header with the token from `getIdToken(false)` (cached, refreshed by Firebase near expiry). */
fun Request.withBearer(token: String): Request =
    newBuilder().header("Authorization", "Bearer $token").build()

/**
 * Adds `Authorization: Bearer <Firebase ID token>` to requests for the API origin (ADR-012 step 2b).
 * Without a user, or with an invalid one, the request goes without a header and the 401 path in
 * [TokenAuthenticator] decides. Runs on an OkHttp thread, so the blocking token call is allowed.
 */
class AuthInterceptor(
    private val apiBaseUrl: HttpUrl,
    private val tokens: TokenProvider,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (!request.url.isApiOrigin(apiBaseUrl)) return chain.proceed(request)
        return when (val result = tokens.idToken(forceRefresh = false)) {
            is TokenResult.Token -> chain.proceed(request.withBearer(result.value))
            TokenResult.NoUser, TokenResult.InvalidUser -> chain.proceed(request)
            TokenResult.NetworkFailure -> throw TokenRefreshNetworkException()
            TokenResult.OtherFailure -> throw TokenRefreshFailedException()
        }
    }
}
