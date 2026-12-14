package io.github.shtaigen.shoppinglist.data.auth

import android.content.Context
import android.content.MutableContextWrapper
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.ClearCredentialException
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.gms.tasks.Tasks
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import com.google.firebase.FirebaseException
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.GoogleAuthProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.shtaigen.shoppinglist.R
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/**
 * Firebase Auth with Google through Credential Manager (ADR-006, ADR-012 step 2b).
 * Nothing here is logged: no token, email or name (NFR-02).
 */
@Singleton
class FirebaseAuthRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val auth: FirebaseAuth,
    private val credentialManager: CredentialManager,
    @ApplicationScope private val scope: CoroutineScope,
) : AuthRepository, TokenProvider {
    private val _session = MutableStateFlow(currentState())
    override val session: StateFlow<SessionState> = _session.asStateFlow()

    init {
        // Called on the main thread on registration and on every sign-in or sign-out.
        auth.addAuthStateListener { firebaseAuth ->
            if (firebaseAuth.currentUser != null) {
                _session.value = SessionState.SignedIn
            } else {
                // Keeps SignedOut(expired = true) set by endExpiredSession().
                _session.compareAndSet(SessionState.SignedIn, SessionState.SignedOut(expired = false))
            }
        }
    }

    private fun currentState(): SessionState =
        if (auth.currentUser != null) SessionState.SignedIn else SessionState.SignedOut(expired = false)

    override suspend fun signInWithGoogle(host: SignInHost): SignInResult {
        // The button flow uses GetSignInWithGoogleOption; no nonce (ADR-012 step 2b).
        val option = GetSignInWithGoogleOption.Builder(context.getString(R.string.default_web_client_id)).build()
        val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
        return try {
            // "pass in a MutableContextWrapper of your foreground Activity to the getCredential() call"
            // (developer.android.com, Implement Sign in with Google). A local: nothing keeps it afterwards.
            val response = credentialManager.getCredential(MutableContextWrapper(host.activity()), request)
            val credential = response.credential
            if (credential !is CustomCredential ||
                credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
            ) {
                return SignInResult.Failed
            }
            val idToken = GoogleIdTokenCredential.createFrom(credential.data).idToken
            auth.signInWithCredential(GoogleAuthProvider.getCredential(idToken, null)).await()
            SignInResult.Success
        } catch (_: GetCredentialCancellationException) {
            SignInResult.Cancelled
        } catch (_: NoCredentialException) {
            SignInResult.NoGoogleAccount
        } catch (_: GetCredentialException) {
            SignInResult.Failed
        } catch (_: GoogleIdTokenParsingException) {
            SignInResult.Failed
        } catch (_: FirebaseNetworkException) {
            SignInResult.NoConnection
        } catch (_: FirebaseException) {
            SignInResult.Failed
        }
    }

    override suspend fun signOut() {
        auth.signOut()
        try {
            // Clears the provider's session, so the next sign-in offers every account (FR-02).
            credentialManager.clearCredentialState(ClearCredentialStateRequest())
        } catch (_: ClearCredentialException) {
            // Firebase is signed out already; the stored credential state only affects the next picker.
        }
    }

    override fun idToken(forceRefresh: Boolean): TokenResult {
        val user = auth.currentUser ?: return TokenResult.NoUser
        return try {
            val token = Tasks.await(user.getIdToken(forceRefresh), TOKEN_TIMEOUT_SECONDS, TimeUnit.SECONDS).token
            if (token == null) TokenResult.NoUser else TokenResult.Token(token)
        } catch (e: ExecutionException) {
            when (e.cause) {
                is FirebaseAuthInvalidUserException -> TokenResult.InvalidUser
                is FirebaseNetworkException -> TokenResult.NetworkFailure
                else -> TokenResult.OtherFailure
            }
        } catch (_: TimeoutException) {
            TokenResult.NetworkFailure
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            TokenResult.NetworkFailure
        }
    }

    override fun endExpiredSession() {
        // Only the first caller wins, so concurrent 401s sign out once, and a user who has
        // signed out already gets no "expired" message.
        if (_session.compareAndSet(SessionState.SignedIn, SessionState.SignedOut(expired = true))) {
            scope.launch { signOut() }
        }
    }

    private companion object {
        const val TOKEN_TIMEOUT_SECONDS = 10L
    }
}
