package io.github.shtaigen.shoppinglist.data.groups

import io.github.shtaigen.shoppinglist.data.network.ApiResult
import io.github.shtaigen.shoppinglist.data.network.apiCall
import javax.inject.Inject

interface GroupsRepository {
    suspend fun myGroups(): ApiResult<List<Group>>

    /** [name] is already stripped by the client rules (BR-16); the server checks it again. */
    suspend fun create(name: String): ApiResult<Group>
}

class NetworkGroupsRepository @Inject constructor(
    private val api: GroupsApi,
) : GroupsRepository {
    override suspend fun myGroups(): ApiResult<List<Group>> = apiCall { api.myGroups() }

    override suspend fun create(name: String): ApiResult<Group> = apiCall { api.create(CreateGroupRequest(name)) }
}
