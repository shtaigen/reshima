package io.github.shtaigen.shoppinglist.feature.groups

import io.github.shtaigen.shoppinglist.data.auth.FakeTokenProvider
import io.github.shtaigen.shoppinglist.data.groups.Group
import io.github.shtaigen.shoppinglist.data.groups.GroupsApi
import io.github.shtaigen.shoppinglist.data.groups.GroupsRepository
import io.github.shtaigen.shoppinglist.data.groups.NetworkGroupsRepository
import io.github.shtaigen.shoppinglist.data.network.ApiTestServer
import io.github.shtaigen.shoppinglist.data.network.ApiResult
import io.github.shtaigen.shoppinglist.data.network.NetworkModule
import io.github.shtaigen.shoppinglist.data.network.apiRetrofit
import io.github.shtaigen.shoppinglist.testing.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * ADR-006 and ADR-012 step 2b through the whole stack (ViewModel, repository, Retrofit, the production
 * OkHttp client): a 503 shows its own text with "Retry" and never signs out. Kills mutation M2.
 */
class MyGroupsNetworkTest {
    @get:Rule
    val main = MainDispatcherRule(UnconfinedTestDispatcher())

    private lateinit var server: MockWebServer
    private val tokens = FakeTokenProvider()

    @Before
    fun setUp() {
        server = ApiTestServer.start()
    }

    @After
    fun tearDown() {
        server.close()
    }

    @Test
    fun `ADR-006 a 503 from the server shows the 503 error with Retry and no sign-out`() =
        runTest {
            server.enqueue(MockResponse(code = 503))
            val apiBase = ApiTestServer.url(server)
            val retrofit = apiRetrofit(apiBase, ApiTestServer.client(apiBase, tokens), NetworkModule.provideJson())
            val loaded = CompletableDeferred<Unit>()
            val network = NetworkGroupsRepository(retrofit.create(GroupsApi::class.java))
            // Signals when the real call has returned, so the state is checked after it, not by a timeout.
            val repository =
                object : GroupsRepository by network {
                    override suspend fun myGroups(): ApiResult<List<Group>> =
                        network.myGroups().also { loaded.complete(Unit) }
                }
            val viewModel = MyGroupsViewModel(repository)
            loaded.await()
            testScheduler.advanceUntilIdle()
            assertEquals(MyGroupsUiState.Error(LoadError.UNAVAILABLE), viewModel.uiState.value)
            assertEquals(0, tokens.refreshCalls.get())
            assertEquals(0, tokens.expiredSessionEnds.get())
        }
}
