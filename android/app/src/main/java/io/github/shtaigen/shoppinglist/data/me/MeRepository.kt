package io.github.shtaigen.shoppinglist.data.me

import io.github.shtaigen.shoppinglist.data.network.ApiResult
import io.github.shtaigen.shoppinglist.data.network.apiCall
import javax.inject.Inject

interface MeRepository {
    /** The caller's `users.id` (ADR-006). */
    suspend fun myId(): ApiResult<Long>
}

class NetworkMeRepository @Inject constructor(
    private val api: MeApi,
) : MeRepository {
    override suspend fun myId(): ApiResult<Long> = apiCall { api.me().id }
}
