package io.github.shtaigen.shoppinglist.data.groups

import kotlinx.serialization.Serializable

/**
 * The `group` of ADR-007 ("Group settings"): every group response has this shape. The schedule is
 * kept as sent (`MONDAY`..`SUNDAY`, `HH:mm`, a zone id) until the settings screen uses it (step 2c).
 */
@Serializable
data class Group(
    val id: Long,
    val name: String,
    val role: GroupRole,
    val closeDayOfWeek: String,
    val closeLocalTime: String,
    val timeZone: String,
)

@Serializable
enum class GroupRole { ADMIN, MEMBER }

@Serializable
data class CreateGroupRequest(val name: String)
