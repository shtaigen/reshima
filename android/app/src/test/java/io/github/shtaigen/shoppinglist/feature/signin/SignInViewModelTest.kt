package io.github.shtaigen.shoppinglist.feature.signin

import io.github.shtaigen.shoppinglist.data.auth.FakeAuthRepository
import io.github.shtaigen.shoppinglist.data.auth.SessionState
import io.github.shtaigen.shoppinglist.data.auth.SignInHost
import io.github.shtaigen.shoppinglist.data.auth.SignInResult
import io.github.shtaigen.shoppinglist.testing.MainDispatcherRule
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** FR-01 sign-in with Google; ADR-012 step 2b messages. */
class SignInViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    // Never called by the fake repository; keeps the test free of Android types.
    private val host = SignInHost { error("not used on the JVM") }

    private fun assertSignIn(result: SignInResult, expected: SignInUiState) =
        runTest {
            val auth = FakeAuthRepository(signInResult = result)
            val viewModel = SignInViewModel(auth)
            viewModel.onSignInClick(host)
            assertEquals(SignInUiState.InProgress, viewModel.uiState.value)
            testScheduler.advanceUntilIdle()
            assertEquals(expected, viewModel.uiState.value)
            assertEquals(1, auth.signInCalls)
        }

    @Test
    fun `FR-01 a successful sign-in signs in and shows no message`() {
        assertSignIn(SignInResult.Success, SignInUiState.Idle(null))
    }

    @Test
    fun `ADR-012 a cancelled picker shows nothing`() {
        assertSignIn(SignInResult.Cancelled, SignInUiState.Idle(null))
    }

    @Test
    fun `ADR-012 no Google account on the phone shows its message`() {
        assertSignIn(SignInResult.NoGoogleAccount, SignInUiState.Idle(SignInMessage.NO_GOOGLE_ACCOUNT))
    }

    @Test
    fun `ADR-012 a network failure shows no connection`() {
        assertSignIn(SignInResult.NoConnection, SignInUiState.Idle(SignInMessage.NO_CONNECTION))
    }

    @Test
    fun `ADR-012 another failure shows sign-in failed`() {
        assertSignIn(SignInResult.Failed, SignInUiState.Idle(SignInMessage.FAILED))
    }

    @Test
    fun `ADR-012 after an expired session the screen opens with the expired message`() {
        val viewModel = SignInViewModel(FakeAuthRepository(initial = SessionState.SignedOut(expired = true)))
        assertEquals(SignInUiState.Idle(SignInMessage.EXPIRED), viewModel.uiState.value)
    }

    @Test
    fun `ADR-012 after a sign-out by the user there is no message`() {
        val viewModel = SignInViewModel(FakeAuthRepository(initial = SessionState.SignedOut(expired = false)))
        assertEquals(SignInUiState.Idle(null), viewModel.uiState.value)
    }

    @Test
    fun `FR-01 a second tap while signing in does not start a second sign-in`() =
        runTest {
            val auth = FakeAuthRepository()
            val viewModel = SignInViewModel(auth)
            viewModel.onSignInClick(host)
            viewModel.onSignInClick(host)
            testScheduler.advanceUntilIdle()
            assertEquals(1, auth.signInCalls)
        }
}
