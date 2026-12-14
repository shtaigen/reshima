package io.github.shtaigen.shoppinglist.data.network

import java.io.IOException

/**
 * Getting the Firebase ID token failed for network reasons: the call fails as a network error and
 * the user stays signed in (ADR-012 step 2b). An [IOException], so OkHttp and Retrofit pass it on.
 */
class TokenRefreshNetworkException : IOException("The ID token could not be fetched: network failure")

/** Getting the token failed for another reason (not an invalid user): a general error, no sign-out. */
class TokenRefreshFailedException : IOException("The ID token could not be fetched")
