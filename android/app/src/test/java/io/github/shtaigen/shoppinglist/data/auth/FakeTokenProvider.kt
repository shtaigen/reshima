package io.github.shtaigen.shoppinglist.data.auth

import java.util.concurrent.atomic.AtomicInteger

/** Called on OkHttp threads, so the counters are atomic. */
class FakeTokenProvider(
    var cached: TokenResult = TokenResult.Token("t1"),
    var refreshed: TokenResult = TokenResult.Token("t2"),
) : TokenProvider {
    val cachedCalls = AtomicInteger()
    val refreshCalls = AtomicInteger()
    val expiredSessionEnds = AtomicInteger()

    override fun idToken(forceRefresh: Boolean): TokenResult =
        if (forceRefresh) {
            refreshCalls.incrementAndGet()
            refreshed
        } else {
            cachedCalls.incrementAndGet()
            cached
        }

    override fun endExpiredSession() {
        expiredSessionEnds.incrementAndGet()
    }
}
