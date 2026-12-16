package io.github.shtaigen.shoppinglist.data.me

import kotlinx.serialization.Serializable

/**
 * `GET /api/me` (ADR-006) as the app uses it: only `id`, to find the caller's row among the members.
 * `email` and `displayName` are not modelled (`ignoreUnknownKeys`), so they are never kept or logged (NFR-02).
 */
@Serializable
data class Me(val id: Long)
