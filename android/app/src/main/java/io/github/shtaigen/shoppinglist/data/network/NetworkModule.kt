package io.github.shtaigen.shoppinglist.data.network

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import io.github.shtaigen.shoppinglist.BuildConfig
import io.github.shtaigen.shoppinglist.data.auth.TokenProvider
import io.github.shtaigen.shoppinglist.data.groups.GroupsApi
import io.github.shtaigen.shoppinglist.data.me.MeApi
import javax.inject.Qualifier
import javax.inject.Singleton
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

/** `BuildConfig.API_BASE_URL` of the build type (ADR-012 step 2b). */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ApiBaseUrl

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {
    @Provides
    @Singleton
    fun provideJson(): Json = Json { ignoreUnknownKeys = true }

    @Provides
    @Singleton
    @ApiBaseUrl
    fun provideApiBaseUrl(): HttpUrl = BuildConfig.API_BASE_URL.toHttpUrl()

    @Provides
    @Singleton
    fun provideOkHttpClient(@ApiBaseUrl apiBaseUrl: HttpUrl, tokens: TokenProvider): OkHttpClient =
        apiClient(OkHttpClient.Builder(), apiBaseUrl, tokens)

    @Provides
    @Singleton
    fun provideRetrofit(@ApiBaseUrl apiBaseUrl: HttpUrl, client: OkHttpClient, json: Json): Retrofit =
        apiRetrofit(apiBaseUrl, client, json)

    @Provides
    @Singleton
    fun provideGroupsApi(retrofit: Retrofit): GroupsApi = retrofit.create(GroupsApi::class.java)

    @Provides
    @Singleton
    fun provideMeApi(retrofit: Retrofit): MeApi = retrofit.create(MeApi::class.java)
}

/**
 * The API client, shared with the tests. No HTTP logging interceptor: it would log the token (NFR-02).
 * No automatic retries, also inside OkHttp: its default can resend a POST after a connection failure
 * and create a group twice (ADR-012 step 2b).
 */
fun apiClient(builder: OkHttpClient.Builder, apiBaseUrl: HttpUrl, tokens: TokenProvider): OkHttpClient =
    builder
        .addInterceptor(AuthInterceptor(apiBaseUrl, tokens))
        .authenticator(TokenAuthenticator(apiBaseUrl, tokens))
        .retryOnConnectionFailure(false)
        .build()

fun apiRetrofit(apiBaseUrl: HttpUrl, client: OkHttpClient, json: Json): Retrofit =
    Retrofit.Builder()
        .baseUrl(apiBaseUrl)
        .client(client)
        .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
        .build()
