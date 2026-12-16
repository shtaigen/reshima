package io.github.shtaigen.shoppinglist.data.groups

import io.github.shtaigen.shoppinglist.data.network.ApiResult
import io.github.shtaigen.shoppinglist.data.network.apiCall
import javax.inject.Inject

interface GroupsRepository {
    suspend fun myGroups(): ApiResult<List<Group>>

    /** [name] is already stripped by the client rules (BR-16); the server checks it again. */
    suspend fun create(name: String): ApiResult<Group>

    suspend fun group(groupId: Long): ApiResult<Group>

    suspend fun members(groupId: Long): ApiResult<List<Member>>

    suspend fun changeRole(groupId: Long, userId: Long, role: GroupRole): ApiResult<Member>

    /** Removes [userId]; with the caller's own id this is leaving the group (FR-10). */
    suspend fun removeMember(groupId: Long, userId: Long): ApiResult<Unit>
}

class NetworkGroupsRepository @Inject constructor(
    private val api: GroupsApi,
) : GroupsRepository {
    override suspend fun myGroups(): ApiResult<List<Group>> = apiCall { api.myGroups() }

    override suspend fun create(name: String): ApiResult<Group> = apiCall { api.create(CreateGroupRequest(name)) }

    override suspend fun group(groupId: Long): ApiResult<Group> = apiCall { api.group(groupId) }

    override suspend fun members(groupId: Long): ApiResult<List<Member>> = apiCall { api.members(groupId) }

    override suspend fun changeRole(groupId: Long, userId: Long, role: GroupRole): ApiResult<Member> =
        apiCall { api.changeRole(groupId, userId, ChangeRoleRequest(role)) }

    override suspend fun removeMember(groupId: Long, userId: Long): ApiResult<Unit> =
        apiCall { api.removeMember(groupId, userId) }
}
