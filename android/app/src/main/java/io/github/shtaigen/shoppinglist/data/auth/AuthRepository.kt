package io.github.shtaigen.shoppinglist.data.auth

import android.app.Activity
import kotlinx.coroutines.flow.StateFlow

/** Whether a Firebase user is signed in on this device (ADR-006). Navigation follows it (ADR-012). */
sealed interface SessionState {
    data object SignedIn : SessionState

    /** [expired]: the session ended after a second 401 or an invalid user (ADR-012), not by the user. */
    data class SignedOut(val expired: Boolean) : SessionState
}

/**
 * Gives the foreground Activity to Credential Manager for the sign-in UI. A function, so ViewModels
 * hold no Android type and are tested on the JVM; the Activity is used only during the call.
 */
fun interface SignInHost {
    fun activity(): Activity
}

sealed interface SignInResult {
    data object Success : SignInResult

    /** The user closed the picker: no message (ADR-012). */
    data object Cancelled : SignInResult

    data object NoGoogleAccount : SignInResult

    data object NoConnection : SignInResult

    data object Failed : SignInResult
}

/** The session as the UI sees it: sign in with Google (FR-01) and sign out (FR-02). */
interface AuthRepository {
    val session: StateFlow<SessionState>

    suspend fun signInWithGoogle(host: SignInHost): SignInResult

    suspend fun signOut()
}
