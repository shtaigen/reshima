package io.github.shtaigen.shoppinglist.data.groups

import io.github.shtaigen.shoppinglist.data.network.ApiResult

class FakeGroupsRepository : GroupsRepository {
    val myGroupsResults = ArrayDeque<ApiResult<List<Group>>>()
    val createResults = ArrayDeque<ApiResult<Group>>()
    var myGroupsCalls = 0
    val createdNames = mutableListOf<String>()

    override suspend fun myGroups(): ApiResult<List<Group>> {
        myGroupsCalls++
        return myGroupsResults.removeFirst()
    }

    override suspend fun create(name: String): ApiResult<Group> {
        createdNames += name
        return createResults.removeFirst()
    }

    companion object {
        fun group(id: Long, name: String, role: GroupRole = GroupRole.ADMIN) =
            Group(id, name, role, closeDayOfWeek = "SATURDAY", closeLocalTime = "22:00", timeZone = "Asia/Jerusalem")
    }
}
