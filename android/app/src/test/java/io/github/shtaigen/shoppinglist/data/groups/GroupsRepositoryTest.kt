package io.github.shtaigen.shoppinglist.data.groups

import io.github.shtaigen.shoppinglist.data.auth.FakeTokenProvider
import io.github.shtaigen.shoppinglist.data.network.ApiError
import io.github.shtaigen.shoppinglist.data.network.ApiResult
import io.github.shtaigen.shoppinglist.data.network.ApiTestServer
import io.github.shtaigen.shoppinglist.data.network.NetworkModule
import io.github.shtaigen.shoppinglist.data.network.apiRetrofit
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Headers.Companion.headersOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/** FR-04, FR-05, ADR-007 group shape, ADR-012 step 2b JSON (`ignoreUnknownKeys`). */
class GroupsRepositoryTest {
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

    private fun repository(): GroupsRepository {
        val apiBase = ApiTestServer.url(server)
        val retrofit = apiRetrofit(apiBase, ApiTestServer.client(apiBase, tokens), NetworkModule.provideJson())
        return NetworkGroupsRepository(retrofit.create(GroupsApi::class.java))
    }

    private fun json(body: String, code: Int = 200) =
        MockResponse(code = code, headers = headersOf("Content-Type", "application/json"), body = body)

    @Test
    fun `FR-05 ADR-007 the full group shape is read`() =
        runTest {
            server.enqueue(
                json(
                    """[{"id":7,"name":"Home","role":"ADMIN","closeDayOfWeek":"SATURDAY",
                       "closeLocalTime":"22:00","timeZone":"Asia/Jerusalem"},
                       {"id":9,"name":"Work","role":"MEMBER","closeDayOfWeek":"FRIDAY",
                       "closeLocalTime":"08:30","timeZone":"Europe/Moscow"}]""",
                ),
            )
            val result = repository().myGroups()
            assertEquals(
                ApiResult.Success(
                    listOf(
                        Group(7, "Home", GroupRole.ADMIN, "SATURDAY", "22:00", "Asia/Jerusalem"),
                        Group(9, "Work", GroupRole.MEMBER, "FRIDAY", "08:30", "Europe/Moscow"),
                    ),
                ),
                result,
            )
            val request = server.takeRequest()
            assertEquals("GET", request.method)
            assertEquals("/api/groups", request.target)
        }

    @Test
    fun `ADR-012 an unknown field is ignored`() =
        runTest {
            server.enqueue(
                json(
                    """[{"id":1,"name":"Home","role":"MEMBER","closeDayOfWeek":"SUNDAY","closeLocalTime":"00:00",
                       "timeZone":"UTC","memberCount":3,"future":{"x":1}}]""",
                ),
            )
            assertEquals(
                ApiResult.Success(listOf(Group(1, "Home", GroupRole.MEMBER, "SUNDAY", "00:00", "UTC"))),
                repository().myGroups(),
            )
        }

    @Test
    fun `FR-04 create posts the name and reads the 201 group`() =
        runTest {
            server.enqueue(
                json(
                    """{"id":3,"name":"Home","role":"ADMIN","closeDayOfWeek":"SATURDAY","closeLocalTime":"22:00",
                       "timeZone":"Asia/Jerusalem"}""",
                    code = 201,
                ),
            )
            assertEquals(
                ApiResult.Success(Group(3, "Home", GroupRole.ADMIN, "SATURDAY", "22:00", "Asia/Jerusalem")),
                repository().create("Home"),
            )
            val request = server.takeRequest()
            assertEquals("POST", request.method)
            assertEquals("/api/groups", request.target)
            assertEquals("""{"name":"Home"}""", request.body?.utf8())
        }

    @Test
    fun `BR-16 a 400 on create is BAD_REQUEST`() =
        runTest {
            server.enqueue(json("""{"status":400,"detail":"The request is invalid."}""", code = 400))
            assertEquals(ApiResult.Failure(ApiError.BAD_REQUEST), repository().create("x"))
        }

    @Test
    fun `ADR-006 a 503 is UNAVAILABLE without a sign-out`() =
        runTest {
            server.enqueue(json("""{"status":503}""", code = 503))
            assertEquals(ApiResult.Failure(ApiError.UNAVAILABLE), repository().myGroups())
            assertEquals(0, tokens.expiredSessionEnds.get())
        }

    @Test
    fun `ADR-012 no server is NO_CONNECTION without a sign-out`() =
        runTest {
            val repository = repository()
            server.close()
            assertEquals(ApiResult.Failure(ApiError.NO_CONNECTION), repository.myGroups())
            assertEquals(0, tokens.expiredSessionEnds.get())
        }
}
