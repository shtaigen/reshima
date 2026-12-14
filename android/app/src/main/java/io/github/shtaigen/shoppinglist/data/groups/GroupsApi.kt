package io.github.shtaigen.shoppinglist.data.groups

import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST

/** ADR-007 groups API; paths are relative to `API_BASE_URL`. */
interface GroupsApi {
    /** FR-05: the caller's groups, ordered by name, id (NFR-05). */
    @GET("api/groups")
    suspend fun myGroups(): List<Group>

    /** FR-04: 201 with the new group; the caller becomes its ADMIN. */
    @POST("api/groups")
    suspend fun create(@Body body: CreateGroupRequest): Group
}
