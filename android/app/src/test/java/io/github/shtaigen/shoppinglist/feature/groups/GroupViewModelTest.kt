package io.github.shtaigen.shoppinglist.feature.groups

import app.cash.turbine.test
import io.github.shtaigen.shoppinglist.data.groups.FakeGroupsRepository
import io.github.shtaigen.shoppinglist.data.groups.FakeGroupsRepository.Companion.group
import io.github.shtaigen.shoppinglist.data.groups.FakeGroupsRepository.Companion.member
import io.github.shtaigen.shoppinglist.data.groups.Group
import io.github.shtaigen.shoppinglist.data.groups.GroupRole
import io.github.shtaigen.shoppinglist.data.groups.Member
import io.github.shtaigen.shoppinglist.data.me.FakeMeRepository
import io.github.shtaigen.shoppinglist.data.network.ApiError
import io.github.shtaigen.shoppinglist.data.network.ApiResult
import io.github.shtaigen.shoppinglist.data.network.ConflictCodes
import io.github.shtaigen.shoppinglist.testing.MainDispatcherRule
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The group screen: FR-08, FR-09, FR-10, BR-01, BR-02, BR-03; ADR-012 step 2c-1. */
class GroupViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val groups = FakeGroupsRepository()
    private val me = FakeMeRepository()

    private val home = group(GROUP_ID, "Home", GroupRole.ADMIN)
    private val alice = member(ME, "Alice", GroupRole.ADMIN)
    private val bob = member(BOB, "Bob", GroupRole.MEMBER)
    private val carol = member(CAROL, "Carol", GroupRole.ADMIN)

    private fun enqueueLoad(group: Group = home, members: List<Member> = listOf(alice, bob)) {
        groups.groupResults += ApiResult.Success(group)
        groups.membersResults += ApiResult.Success(members)
        me.results += ApiResult.Success(ME)
    }

    private fun enqueueRefresh(group: Group? = home, members: List<Member>) {
        group?.let { groups.groupResults += ApiResult.Success(it) }
        groups.membersResults += ApiResult.Success(members)
    }

    private fun TestScope.loadedViewModel(): GroupViewModel =
        GroupViewModel(GROUP_ID, groups, me).also { testScheduler.advanceUntilIdle() }

    private fun GroupViewModel.content(): GroupUiState.Content = uiState.value as GroupUiState.Content

    private fun GroupUiState.Content.actionsOf(userId: Long) = rows.single { it.member.userId == userId }.actions

    // --- Loading (FR-08) ---

    @Test
    fun `FR-08 loading then the group and its members with the caller marked`() =
        runTest {
            enqueueLoad()
            GroupViewModel(GROUP_ID, groups, me).uiState.test {
                assertEquals(GroupUiState.Loading, awaitItem())
                val content = awaitItem() as GroupUiState.Content
                assertEquals(home, content.group)
                assertEquals(listOf(alice, bob), content.rows.map { it.member })
                assertEquals(listOf(true, false), content.rows.map { it.isMe })
            }
            assertEquals(1, me.calls)
        }

    @Test
    fun `ADR-012 each load error shows its state, and Retry loads all three again`() =
        runTest {
            groups.groupResults += ApiResult.Failure(ApiError.UNAVAILABLE)
            groups.membersResults += ApiResult.Success(listOf(alice))
            me.results += ApiResult.Success(ME)
            val viewModel = loadedViewModel()
            assertEquals(GroupUiState.Error(LoadError.UNAVAILABLE), viewModel.uiState.value)

            groups.groupResults += ApiResult.Success(home)
            groups.membersResults += ApiResult.Failure(ApiError.NO_CONNECTION)
            me.results += ApiResult.Success(ME)
            viewModel.onRetry()
            testScheduler.advanceUntilIdle()
            assertEquals(GroupUiState.Error(LoadError.NO_CONNECTION), viewModel.uiState.value)

            // Only /api/me fails: still one error.
            groups.groupResults += ApiResult.Success(home)
            groups.membersResults += ApiResult.Success(listOf(alice))
            me.results += ApiResult.Failure(ApiError.OTHER)
            viewModel.onRetry()
            testScheduler.advanceUntilIdle()
            assertEquals(GroupUiState.Error(LoadError.OTHER), viewModel.uiState.value)

            enqueueLoad()
            viewModel.onRetry()
            testScheduler.advanceUntilIdle()
            assertTrue(viewModel.uiState.value is GroupUiState.Content)
            assertEquals(4, groups.groupCalls)
            assertEquals(4, groups.membersCalls)
            assertEquals(4, me.calls)
        }

    @Test
    fun `ADR-012 a final 401 shows no error, navigation leaves for sign-in`() =
        runTest {
            groups.groupResults += ApiResult.Failure(ApiError.UNAUTHORIZED)
            groups.membersResults += ApiResult.Failure(ApiError.UNAUTHORIZED)
            me.results += ApiResult.Failure(ApiError.UNAUTHORIZED)
            assertEquals(GroupUiState.Loading, loadedViewModel().uiState.value)
        }

    @Test
    fun `BR-01 a 404 on load is the gone state`() =
        runTest {
            groups.groupResults += ApiResult.Failure(ApiError.NOT_FOUND)
            groups.membersResults += ApiResult.Failure(ApiError.NOT_FOUND)
            me.results += ApiResult.Success(ME)
            assertEquals(GroupUiState.Gone, loadedViewModel().uiState.value)
        }

    // --- Menus (BR-02) ---

    @Test
    fun `BR-02 an ADMIN gets the missing role and Remove on others, and only Make member on the own row`() =
        runTest {
            enqueueLoad(members = listOf(alice, bob, carol))
            val content = loadedViewModel().content()
            assertEquals(listOf(MemberAction.MAKE_MEMBER), content.actionsOf(ME))
            assertEquals(listOf(MemberAction.MAKE_ADMIN, MemberAction.REMOVE), content.actionsOf(BOB))
            assertEquals(listOf(MemberAction.MAKE_MEMBER, MemberAction.REMOVE), content.actionsOf(CAROL))
        }

    @Test
    fun `BR-02 a MEMBER gets no menus and an action not offered is ignored`() =
        runTest {
            val meAsMember = member(ME, "Alice", GroupRole.MEMBER)
            enqueueLoad(group = group(GROUP_ID, "Home", GroupRole.MEMBER), members = listOf(carol, meAsMember, bob))
            val viewModel = loadedViewModel()
            assertTrue(viewModel.content().rows.all { it.actions.isEmpty() })
            viewModel.onAction(BOB, MemberAction.REMOVE)
            viewModel.onAction(BOB, MemberAction.MAKE_ADMIN)
            testScheduler.advanceUntilIdle()
            assertNull(viewModel.content().dialog)
            assertTrue(groups.roleChanges.isEmpty())
        }

    // --- Role change (FR-09) ---

    @Test
    fun `FR-09 make admin changes the role at once and reloads the group and the members`() =
        runTest {
            enqueueLoad()
            val viewModel = loadedViewModel()
            val bobAdmin = bob.copy(role = GroupRole.ADMIN)
            groups.changeRoleResults += ApiResult.Success(bobAdmin)
            enqueueRefresh(members = listOf(alice, bobAdmin))
            viewModel.onAction(BOB, MemberAction.MAKE_ADMIN)
            assertTrue(viewModel.content().busy)
            testScheduler.advanceUntilIdle()
            assertEquals(listOf(Triple(GROUP_ID, BOB, GroupRole.ADMIN)), groups.roleChanges)
            val content = viewModel.content()
            assertFalse(content.busy)
            assertEquals(listOf(MemberAction.MAKE_MEMBER, MemberAction.REMOVE), content.actionsOf(BOB))
            assertEquals(2, groups.groupCalls)
            assertEquals(2, groups.membersCalls)
            assertEquals(1, me.calls)
        }

    @Test
    fun `FR-09 a second action while one runs is ignored`() =
        runTest {
            enqueueLoad()
            val viewModel = loadedViewModel()
            groups.changeRoleResults += ApiResult.Success(bob.copy(role = GroupRole.ADMIN))
            enqueueRefresh(members = listOf(alice, bob.copy(role = GroupRole.ADMIN)))
            viewModel.onAction(BOB, MemberAction.MAKE_ADMIN)
            viewModel.onAction(BOB, MemberAction.MAKE_ADMIN)
            viewModel.onLeaveClick()
            testScheduler.advanceUntilIdle()
            assertEquals(1, groups.roleChanges.size)
            assertNull(viewModel.content().dialog)
        }

    @Test
    fun `FR-09 self-demotion asks first, then the MEMBER view has no menus`() =
        runTest {
            enqueueLoad(members = listOf(alice, carol))
            val viewModel = loadedViewModel()
            viewModel.onAction(ME, MemberAction.MAKE_MEMBER)
            assertEquals(GroupDialog.ConfirmSelfDemotion, viewModel.content().dialog)
            assertTrue(groups.roleChanges.isEmpty())

            val aliceMember = alice.copy(role = GroupRole.MEMBER)
            groups.changeRoleResults += ApiResult.Success(aliceMember)
            enqueueRefresh(group = home.copy(role = GroupRole.MEMBER), members = listOf(aliceMember, carol))
            viewModel.onDialogConfirm()
            testScheduler.advanceUntilIdle()
            assertEquals(listOf(Triple(GROUP_ID, ME, GroupRole.MEMBER)), groups.roleChanges)
            val content = viewModel.content()
            assertEquals(GroupRole.MEMBER, content.group.role)
            assertNull(content.dialog)
            assertTrue(content.rows.all { it.actions.isEmpty() })
        }

    @Test
    fun `BR-03 self-demotion of the last ADMIN shows LAST_ADMIN and keeps the screen`() =
        runTest {
            enqueueLoad()
            val viewModel = loadedViewModel()
            val before = viewModel.content().rows
            groups.changeRoleResults += ApiResult.Failure(ApiError.Conflict(ConflictCodes.LAST_ADMIN))
            viewModel.onAction(ME, MemberAction.MAKE_MEMBER)
            viewModel.onDialogConfirm()
            testScheduler.advanceUntilIdle()
            val content = viewModel.content()
            assertEquals(GroupMessage.LAST_ADMIN, content.message)
            assertFalse(content.busy)
            assertEquals(before, content.rows)
            assertEquals(1, groups.groupCalls)
        }

    // --- Remove and leave (FR-10, BR-03) ---

    @Test
    fun `FR-10 remove asks first, then reloads only the members`() =
        runTest {
            enqueueLoad()
            val viewModel = loadedViewModel()
            viewModel.onAction(BOB, MemberAction.REMOVE)
            assertEquals(GroupDialog.ConfirmRemove(bob), viewModel.content().dialog)
            assertTrue(groups.removals.isEmpty())

            groups.removeResults += ApiResult.Success(Unit)
            enqueueRefresh(group = null, members = listOf(alice))
            viewModel.onDialogConfirm()
            testScheduler.advanceUntilIdle()
            assertEquals(listOf(GROUP_ID to BOB), groups.removals)
            assertEquals(listOf(alice), viewModel.content().rows.map { it.member })
            assertEquals(1, groups.groupCalls)
            assertEquals(2, groups.membersCalls)
        }

    @Test
    fun `FR-10 leave asks first, removes the caller and closes the screen`() =
        runTest {
            enqueueLoad(members = listOf(alice, carol))
            val viewModel = loadedViewModel()
            viewModel.onLeaveClick()
            assertEquals(GroupDialog.ConfirmLeave(onlyMember = false), viewModel.content().dialog)
            groups.removeResults += ApiResult.Success(Unit)
            viewModel.onDialogConfirm()
            testScheduler.advanceUntilIdle()
            assertEquals(listOf(GROUP_ID to ME), groups.removals)
            assertEquals(GroupUiState.Left, viewModel.uiState.value)
        }

    @Test
    fun `BR-03 the only member is warned that leaving deletes the group, and Cancel does nothing`() =
        runTest {
            enqueueLoad(members = listOf(alice))
            val viewModel = loadedViewModel()
            viewModel.onLeaveClick()
            assertEquals(GroupDialog.ConfirmLeave(onlyMember = true), viewModel.content().dialog)
            viewModel.onDialogDismiss()
            testScheduler.advanceUntilIdle()
            assertNull(viewModel.content().dialog)
            assertTrue(groups.removals.isEmpty())
        }

    @Test
    fun `BR-03 the only ADMIN leaving while a MEMBER remains gets LAST_ADMIN and stays on the screen`() =
        runTest {
            enqueueLoad(members = listOf(alice, bob))
            val viewModel = loadedViewModel()
            viewModel.onLeaveClick()
            assertEquals(GroupDialog.ConfirmLeave(onlyMember = false), viewModel.content().dialog)
            groups.removeResults += ApiResult.Failure(ApiError.Conflict(ConflictCodes.LAST_ADMIN))
            viewModel.onDialogConfirm()
            testScheduler.advanceUntilIdle()
            assertEquals(listOf(GROUP_ID to ME), groups.removals)
            val state = viewModel.uiState.value
            assertTrue("not Left: nothing is popped", state is GroupUiState.Content)
            state as GroupUiState.Content
            assertEquals(GroupMessage.LAST_ADMIN, state.message)
            assertFalse(state.busy)
            assertNull(state.dialog)
        }

    // --- Errors of actions (ADR-012 step 2c-1) ---

    @Test
    fun `BR-01 a 404 on an action is the gone state`() =
        runTest {
            enqueueLoad()
            val viewModel = loadedViewModel()
            groups.changeRoleResults += ApiResult.Failure(ApiError.NOT_FOUND)
            viewModel.onAction(BOB, MemberAction.MAKE_ADMIN)
            testScheduler.advanceUntilIdle()
            assertEquals(GroupUiState.Gone, viewModel.uiState.value)
        }

    @Test
    fun `BR-02 a 403 on an action says so and reloads, and the menus follow the new role`() =
        runTest {
            enqueueLoad()
            val viewModel = loadedViewModel()
            groups.removeResults += ApiResult.Failure(ApiError.FORBIDDEN)
            val aliceMember = alice.copy(role = GroupRole.MEMBER)
            enqueueRefresh(group = home.copy(role = GroupRole.MEMBER), members = listOf(aliceMember, bob))
            viewModel.onAction(BOB, MemberAction.REMOVE)
            viewModel.onDialogConfirm()
            testScheduler.advanceUntilIdle()
            val content = viewModel.content()
            assertEquals(GroupMessage.NOT_ADMIN, content.message)
            assertEquals(GroupRole.MEMBER, content.group.role)
            assertTrue(content.rows.all { it.actions.isEmpty() })
            assertEquals(2, groups.groupCalls)
        }

    @Test
    fun `ADR-005 a 409 with another or no code, 503 and no connection show their messages`() =
        runTest {
            enqueueLoad()
            val viewModel = loadedViewModel()
            val cases =
                listOf(
                    ApiError.Conflict(null) to GroupMessage.OTHER,
                    ApiError.Conflict("STALE_VERSION") to GroupMessage.OTHER,
                    ApiError.UNAVAILABLE to GroupMessage.UNAVAILABLE,
                    ApiError.NO_CONNECTION to GroupMessage.NO_CONNECTION,
                    ApiError.OTHER to GroupMessage.OTHER,
                )
            for ((error, expected) in cases) {
                groups.changeRoleResults += ApiResult.Failure(error)
                viewModel.onAction(BOB, MemberAction.MAKE_ADMIN)
                testScheduler.advanceUntilIdle()
                val content = viewModel.content()
                assertEquals(error.toString(), expected, content.message)
                assertFalse(content.busy)
                viewModel.onMessageShown(expected)
                assertNull(viewModel.content().message)
            }
        }

    @Test
    fun `ADR-012 a final 401 on an action shows nothing and frees the screen`() =
        runTest {
            enqueueLoad()
            val viewModel = loadedViewModel()
            groups.changeRoleResults += ApiResult.Failure(ApiError.UNAUTHORIZED)
            viewModel.onAction(BOB, MemberAction.MAKE_ADMIN)
            testScheduler.advanceUntilIdle()
            val content = viewModel.content()
            assertNull(content.message)
            assertFalse(content.busy)
        }

    private companion object {
        const val GROUP_ID = 7L
        const val ME = 1L
        const val BOB = 2L
        const val CAROL = 3L
    }
}
