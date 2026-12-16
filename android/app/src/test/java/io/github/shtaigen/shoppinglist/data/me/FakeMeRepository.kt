package io.github.shtaigen.shoppinglist.data.me

import io.github.shtaigen.shoppinglist.data.network.ApiResult

class FakeMeRepository : MeRepository {
    val results = ArrayDeque<ApiResult<Long>>()
    var calls = 0

    override suspend fun myId(): ApiResult<Long> {
        calls++
        return results.removeFirst()
    }
}
