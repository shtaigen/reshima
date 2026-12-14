package io.github.shtaigen.shoppinglist.data.auth

import kotlinx.coroutines.flow.MutableStateFlow

class FakeAuthRepository(
    initial: SessionState = SessionState.SignedOut(expired = false),
    var signInResult: SignInResult = SignInResult.Success,
) : AuthRepository {
    override val session = MutableStateFlow(initial)
    var signInCalls = 0
    var signOutCalls = 0

    override suspend fun signInWithGoogle(host: SignInHost): SignInResult {
        signInCalls++
        if (signInResult == SignInResult.Success) session.value = SessionState.SignedIn
        return signInResult
    }

    override suspend fun signOut() {
        signOutCalls++
        session.value = SessionState.SignedOut(expired = false)
    }
}
