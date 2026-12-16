package io.github.shtaigen.shoppinglist.data.me

import retrofit2.http.GET

/** ADR-006: the caller; paths are relative to `API_BASE_URL`. */
interface MeApi {
    @GET("api/me")
    suspend fun me(): Me
}
