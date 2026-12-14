package io.github.shtaigen.shoppinglist.data.auth

sealed interface TokenResult {
    data class Token(val value: String) : TokenResult {
        override fun toString(): String = "Token(***)" // NFR-02: never printed
    }

    data object NoUser : TokenResult

    /** Firebase says the user is disabled, deleted or its credentials are no longer valid. */
    data object InvalidUser : TokenResult

    data object NetworkFailure : TokenResult

    data object OtherFailure : TokenResult
}

/** The session as the network layer sees it (ADR-012 step 2b). */
interface TokenProvider {
    /** The Firebase ID token. Blocking: call only on an OkHttp thread, never on the main thread. */
    fun idToken(forceRefresh: Boolean): TokenResult

    /**
     * Ends the session after a second 401 or an invalid user; the sign-in screen then shows
     * "Your sign-in has expired". Idempotent and never blocks.
     */
    fun endExpiredSession()
}
