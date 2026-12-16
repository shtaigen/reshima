package io.github.shtaigen.shoppinglist.data.groups

import io.github.shtaigen.shoppinglist.data.network.ApiResult

class FakeGroupsRepository : GroupsRepository {
    val myGroupsResults = ArrayDeque<ApiResult<List<Group>>>()
    val createResults = ArrayDeque<ApiResult<Group>>()
    val groupResults = ArrayDeque<ApiResult<Group>>()
    val membersResults = ArrayDeque<ApiResult<List<Member>>>()
    val changeRoleResults = ArrayDeque<ApiResult<Member>>()
    val removeResults = ArrayDeque<ApiResult<Unit>>()
    var myGroupsCalls = 0
    var groupCalls = 0
    var membersCalls = 0
    val createdNames = mutableListOf<String>()

    /** `(groupId, userId, role)` of every role change. */
    val roleChanges = mutableListOf<Triple<Long, Long, GroupRole>>()

    /** `(groupId, userId)` of every removal or leave. */
    val removals = mutableListOf<Pair<Long, Long>>()

    override suspend fun myGroups(): ApiResult<List<Group>> {
        myGroupsCalls++
        return myGroupsResults.removeFirst()
    }

    override suspend fun create(name: String): ApiResult<Group> {
        createdNames += name
        return createResults.removeFirst()
    }

    override suspend fun group(groupId: Long): ApiResult<Group> {
        groupCalls++
        return groupResults.removeFirst()
    }

    override suspend fun members(groupId: Long): ApiResult<List<Member>> {
        membersCalls++
        return membersResults.removeFirst()
    }

    override suspend fun changeRole(groupId: Long, userId: Long, role: GroupRole): ApiResult<Member> {
        roleChanges += Triple(groupId, userId, role)
        return changeRoleResults.removeFirst()
    }

    override suspend fun removeMember(groupId: Long, userId: Long): ApiResult<Unit> {
        removals += groupId to userId
        return removeResults.removeFirst()
    }

    companion object {
        fun group(id: Long, name: String, role: GroupRole = GroupRole.ADMIN) =
            Group(id, name, role, closeDayOfWeek = "SATURDAY", closeLocalTime = "22:00", timeZone = "Asia/Jerusalem")

        fun member(userId: Long, name: String, role: GroupRole = GroupRole.MEMBER) =
            Member(userId, name, role, joinedAt = "2026-12-14T10:00:00Z")
    }
}
