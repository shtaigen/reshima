package io.github.shtaigen.shoppinglist.data.groups

import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path

/** ADR-007 groups API; paths are relative to `API_BASE_URL`. */
interface GroupsApi {
    /** FR-05: the caller's groups, ordered by name, id (NFR-05). */
    @GET("api/groups")
    suspend fun myGroups(): List<Group>

    /** FR-04: 201 with the new group; the caller becomes its ADMIN. */
    @POST("api/groups")
    suspend fun create(@Body body: CreateGroupRequest): Group

    /** One group with the caller's role; 404 for a non-member (BR-01). */
    @GET("api/groups/{groupId}")
    suspend fun group(@Path("groupId") groupId: Long): Group

    /** FR-08: the members, ordered by `joined_at, user_id`. */
    @GET("api/groups/{groupId}/members")
    suspend fun members(@Path("groupId") groupId: Long): List<Member>

    /** FR-09 (ADMIN): 200 with the member; 409 `LAST_ADMIN` (BR-03). */
    @PUT("api/groups/{groupId}/members/{userId}/role")
    suspend fun changeRole(
        @Path("groupId") groupId: Long,
        @Path("userId") userId: Long,
        @Body body: ChangeRoleRequest,
    ): Member

    /** FR-10: remove (ADMIN) or leave (the caller's own id); 204, so the return type is `Unit`. */
    @DELETE("api/groups/{groupId}/members/{userId}")
    suspend fun removeMember(@Path("groupId") groupId: Long, @Path("userId") userId: Long)
}
