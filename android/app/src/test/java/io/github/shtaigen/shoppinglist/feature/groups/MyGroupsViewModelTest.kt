package io.github.shtaigen.shoppinglist.feature.groups

import app.cash.turbine.test
import io.github.shtaigen.shoppinglist.data.groups.FakeGroupsRepository
import io.github.shtaigen.shoppinglist.data.groups.FakeGroupsRepository.Companion.group
import io.github.shtaigen.shoppinglist.data.network.ApiError
import io.github.shtaigen.shoppinglist.data.network.ApiResult
import io.github.shtaigen.shoppinglist.testing.MainDispatcherRule
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** FR-05 "My groups" and FR-04 "Create group" (BR-16); ADR-012 step 2b states. */
class MyGroupsViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val repository = FakeGroupsRepository()

    @Test
    fun `FR-05 loading then the groups`() =
        runTest {
            val groups = listOf(group(1, "Home"), group(2, "Work"))
            repository.myGroupsResults += ApiResult.Success(groups)
            MyGroupsViewModel(repository).uiState.test {
                assertEquals(MyGroupsUiState.Loading, awaitItem())
                assertEquals(MyGroupsUiState.Content(groups), awaitItem())
            }
        }

    @Test
    fun `FR-05 no groups is the empty state`() =
        runTest {
            repository.myGroupsResults += ApiResult.Success(emptyList())
            MyGroupsViewModel(repository).uiState.test {
                assertEquals(MyGroupsUiState.Loading, awaitItem())
                assertEquals(MyGroupsUiState.Empty, awaitItem())
            }
        }

    @Test
    fun `ADR-012 each error kind has its state, and Retry loads again`() =
        runTest {
            repository.myGroupsResults += ApiResult.Failure(ApiError.UNAVAILABLE)
            repository.myGroupsResults += ApiResult.Failure(ApiError.NO_CONNECTION)
            repository.myGroupsResults += ApiResult.Failure(ApiError.OTHER)
            repository.myGroupsResults += ApiResult.Success(listOf(group(1, "Home")))
            val viewModel = MyGroupsViewModel(repository)
            viewModel.uiState.test {
                assertEquals(MyGroupsUiState.Loading, awaitItem())
                assertEquals(MyGroupsUiState.Error(LoadError.UNAVAILABLE), awaitItem())
                viewModel.onRetry()
                assertEquals(MyGroupsUiState.Loading, awaitItem())
                assertEquals(MyGroupsUiState.Error(LoadError.NO_CONNECTION), awaitItem())
                viewModel.onRetry()
                assertEquals(MyGroupsUiState.Loading, awaitItem())
                assertEquals(MyGroupsUiState.Error(LoadError.OTHER), awaitItem())
                viewModel.onRetry()
                assertEquals(MyGroupsUiState.Loading, awaitItem())
                assertEquals(MyGroupsUiState.Content(listOf(group(1, "Home"))), awaitItem())
            }
            assertEquals(4, repository.myGroupsCalls)
        }

    @Test
    fun `ADR-012 a final 401 shows no error, navigation leaves for sign-in`() =
        runTest {
            repository.myGroupsResults += ApiResult.Failure(ApiError.UNAUTHORIZED)
            val viewModel = MyGroupsViewModel(repository)
            testScheduler.advanceUntilIdle()
            assertEquals(MyGroupsUiState.Loading, viewModel.uiState.value)
        }

    @Test
    fun `BR-16 Create is enabled only for a valid name`() =
        runTest {
            repository.myGroupsResults += ApiResult.Success(emptyList())
            val viewModel = MyGroupsViewModel(repository)
            viewModel.onCreateClick()
            fun editing() = viewModel.createState.value as CreateGroupUiState.Editing
            assertFalse(editing().canCreate)
            viewModel.onNameChange("   ")
            assertEquals(NameCheck.BLANK, editing().check)
            assertFalse(editing().canCreate)
            viewModel.onNameChange("a".repeat(51))
            assertEquals(NameCheck.TOO_LONG, editing().check)
            assertFalse(editing().canCreate)
            viewModel.onNameChange("  Home  ")
            assertEquals(4, editing().length)
            assertTrue(editing().canCreate)
        }

    @Test
    fun `FR-04 a 201 closes the dialog and loads the list again with the stripped name sent`() =
        runTest {
            repository.myGroupsResults += ApiResult.Success(emptyList())
            repository.createResults += ApiResult.Success(group(5, "Home"))
            repository.myGroupsResults += ApiResult.Success(listOf(group(5, "Home")))
            val viewModel = MyGroupsViewModel(repository)
            testScheduler.advanceUntilIdle()
            viewModel.onCreateClick()
            viewModel.onNameChange("  Home  ")
            viewModel.onCreateConfirm()
            testScheduler.advanceUntilIdle()
            assertEquals(listOf("Home"), repository.createdNames)
            assertEquals(CreateGroupUiState.Hidden, viewModel.createState.value)
            assertEquals(MyGroupsUiState.Content(listOf(group(5, "Home"))), viewModel.uiState.value)
            assertEquals(2, repository.myGroupsCalls)
        }

    @Test
    fun `BR-16 a 400 on create shows the name is not valid and keeps the dialog`() =
        runTest {
            assertCreateError(ApiError.BAD_REQUEST, CreateError.NAME_INVALID)
        }

    @Test
    fun `ADR-012 503 and network failures on create show their errors in the dialog`() =
        runTest {
            assertCreateError(ApiError.UNAVAILABLE, CreateError.UNAVAILABLE)
            assertCreateError(ApiError.NO_CONNECTION, CreateError.NO_CONNECTION)
            assertCreateError(ApiError.OTHER, CreateError.OTHER)
        }

    @Test
    fun `ADR-012 step 2b behaviour stays - 404, 403 and 409 on load are the general error`() =
        runTest {
            val errors = listOf(ApiError.NOT_FOUND, ApiError.FORBIDDEN, ApiError.Conflict(null), ApiError.Conflict("X"))
            for (error in errors) {
                repository.myGroupsResults += ApiResult.Failure(error)
                val viewModel = MyGroupsViewModel(repository)
                testScheduler.advanceUntilIdle()
                assertEquals(error.toString(), MyGroupsUiState.Error(LoadError.OTHER), viewModel.uiState.value)
            }
        }

    @Test
    fun `ADR-012 step 2b behaviour stays - 404, 403 and 409 on create are the general error`() =
        runTest {
            assertCreateError(ApiError.NOT_FOUND, CreateError.OTHER)
            assertCreateError(ApiError.FORBIDDEN, CreateError.OTHER)
            assertCreateError(ApiError.Conflict(null), CreateError.OTHER)
        }

    @Test
    fun `FR-10 ADR-012 a GroupsChanged result loads the list again`() =
        runTest {
            repository.myGroupsResults += ApiResult.Success(listOf(group(1, "Home"), group(2, "Solo")))
            repository.myGroupsResults += ApiResult.Success(listOf(group(1, "Home")))
            val viewModel = MyGroupsViewModel(repository)
            testScheduler.advanceUntilIdle()
            viewModel.onGroupsChanged()
            testScheduler.advanceUntilIdle()
            assertEquals(MyGroupsUiState.Content(listOf(group(1, "Home"))), viewModel.uiState.value)
            assertEquals(2, repository.myGroupsCalls)
        }

    private fun kotlinx.coroutines.test.TestScope.assertCreateError(apiError: ApiError, expected: CreateError) {
        repository.myGroupsResults += ApiResult.Success(emptyList())
        repository.createResults += ApiResult.Failure(apiError)
        val viewModel = MyGroupsViewModel(repository)
        testScheduler.advanceUntilIdle()
        viewModel.onCreateClick()
        viewModel.onNameChange("Home")
        viewModel.onCreateConfirm()
        testScheduler.advanceUntilIdle()
        val state = viewModel.createState.value as CreateGroupUiState.Editing
        assertEquals(expected, state.error)
        assertFalse(state.inProgress)
        assertEquals("Home", state.name)
    }
}
