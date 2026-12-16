package io.github.shtaigen.shoppinglist.data.groups

import io.github.shtaigen.shoppinglist.data.auth.FakeTokenProvider
import io.github.shtaigen.shoppinglist.data.network.ApiError
import io.github.shtaigen.shoppinglist.data.network.ApiResult
import io.github.shtaigen.shoppinglist.data.network.ApiTestServer
import io.github.shtaigen.shoppinglist.data.network.ConflictCodes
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

/** FR-04, FR-05, FR-08..FR-10, ADR-007 shapes and paths, ADR-012 steps 2b and 2c-1 JSON (`ignoreUnknownKeys`). */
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

    private fun avi(role: String) =
        """{"userId":12,"displayName":"Avi","role":"$role","joinedAt":"2026-12-08T10:01:00Z"}"""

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

    @Test
    fun `BR-01 ADR-007 one group is read from its path`() =
        runTest {
            server.enqueue(
                json(
                    """{"id":7,"name":"Home","role":"MEMBER","closeDayOfWeek":"SATURDAY","closeLocalTime":"22:00",
                       "timeZone":"Asia/Jerusalem"}""",
                ),
            )
            assertEquals(
                ApiResult.Success(Group(7, "Home", GroupRole.MEMBER, "SATURDAY", "22:00", "Asia/Jerusalem")),
                repository().group(7),
            )
            val request = server.takeRequest()
            assertEquals("GET", request.method)
            assertEquals("/api/groups/7", request.target)
        }

    @Test
    fun `FR-08 ADR-007 the members are read and unknown fields ignored`() =
        runTest {
            server.enqueue(
                json(
                    """[{"userId":1,"displayName":"Alice","role":"ADMIN","joinedAt":"2026-12-08T10:00:00Z"},
                       {"userId":12,"displayName":"אבי","role":"MEMBER","joinedAt":"2026-12-08T10:01:00Z",
                       "future":{"x":1}}]""",
                ),
            )
            assertEquals(
                ApiResult.Success(
                    listOf(
                        Member(1, "Alice", GroupRole.ADMIN, "2026-12-08T10:00:00Z"),
                        Member(12, "אבי", GroupRole.MEMBER, "2026-12-08T10:01:00Z"),
                    ),
                ),
                repository().members(7),
            )
            val request = server.takeRequest()
            assertEquals("GET", request.method)
            assertEquals("/api/groups/7/members", request.target)
        }

    @Test
    fun `FR-09 ADR-007 a role change puts the role and reads the member`() =
        runTest {
            server.enqueue(json(avi("MEMBER")))
            assertEquals(
                ApiResult.Success(Member(12, "Avi", GroupRole.MEMBER, "2026-12-08T10:01:00Z")),
                repository().changeRole(7, 12, GroupRole.MEMBER),
            )
            val request = server.takeRequest()
            assertEquals("PUT", request.method)
            assertEquals("/api/groups/7/members/12/role", request.target)
            assertEquals("""{"role":"MEMBER"}""", request.body?.utf8())
        }

    @Test
    fun `FR-09 ADR-007 make admin sends ADMIN`() =
        runTest {
            server.enqueue(json(avi("ADMIN")))
            repository().changeRole(7, 12, GroupRole.ADMIN)
            assertEquals("""{"role":"ADMIN"}""", server.takeRequest().body?.utf8())
        }

    @Test
    fun `FR-10 ADR-007 a removal deletes the member and a 204 is success`() =
        runTest {
            server.enqueue(MockResponse(code = 204))
            assertEquals(ApiResult.Success(Unit), repository().removeMember(7, 12))
            val request = server.takeRequest()
            assertEquals("DELETE", request.method)
            assertEquals("/api/groups/7/members/12", request.target)
        }

    @Test
    fun `BR-03 ADR-005 a 409 LAST_ADMIN through the real client keeps its code`() =
        runTest {
            server.enqueue(
                MockResponse(
                    code = 409,
                    headers = headersOf("Content-Type", "application/problem+json"),
                    body =
                        """{"title":"Conflict","status":409,"detail":"A group must keep at least one admin.",""" +
                            """"code":"LAST_ADMIN"}""",
                ),
            )
            assertEquals(
                ApiResult.Failure(ApiError.Conflict(ConflictCodes.LAST_ADMIN)),
                repository().removeMember(7, 1),
            )
        }

    @Test
    fun `BR-01 ADR-005 a 404 and a 403 from the server keep their kinds`() =
        runTest {
            val problem = headersOf("Content-Type", "application/problem+json")
            server.enqueue(
                MockResponse(code = 404, headers = problem, body = """{"status":404,"detail":"Not found."}"""),
            )
            server.enqueue(
                MockResponse(code = 403, headers = problem, body = """{"status":403,"detail":"Access is denied."}"""),
            )
            assertEquals(ApiResult.Failure(ApiError.NOT_FOUND), repository().group(7))
            assertEquals(ApiResult.Failure(ApiError.FORBIDDEN), repository().changeRole(7, 12, GroupRole.ADMIN))
        }
}
