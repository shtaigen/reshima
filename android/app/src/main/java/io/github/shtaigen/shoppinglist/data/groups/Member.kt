package io.github.shtaigen.shoppinglist.data.groups

import kotlinx.serialization.Serializable

/**
 * A member of a group as ADR-007 returns it (`GET .../members`, `PUT .../role`); no emails. `joinedAt`
 * is kept as sent (an ISO-8601 instant) until a screen shows it.
 */
@Serializable
data class Member(
    val userId: Long,
    val displayName: String,
    val role: GroupRole,
    val joinedAt: String,
)

/** The body of `PUT .../members/{userId}/role`: `{"role":"ADMIN"}` or `{"role":"MEMBER"}` (ADR-007). */
@Serializable
data class ChangeRoleRequest(val role: GroupRole)
