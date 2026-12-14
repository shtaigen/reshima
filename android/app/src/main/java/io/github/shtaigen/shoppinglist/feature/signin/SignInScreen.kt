package io.github.shtaigen.shoppinglist.feature.signin

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.shtaigen.shoppinglist.R
import io.github.shtaigen.shoppinglist.data.auth.SignInHost

@Composable
fun SignInScreen(viewModel: SignInViewModel) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val activity = LocalActivity.current
    Scaffold { innerPadding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(innerPadding).padding(horizontal = 24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(text = stringResource(R.string.app_name), style = MaterialTheme.typography.headlineLarge)
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.sign_in_subtitle),
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(32.dp))
            val inProgress = uiState == SignInUiState.InProgress
            Button(
                // The Activity is read at the click and passed down only for the duration of the call.
                onClick = { activity?.let { viewModel.onSignInClick(SignInHost { it }) } },
                enabled = !inProgress && activity != null,
            ) {
                Text(stringResource(R.string.sign_in_with_google))
            }
            Spacer(Modifier.height(24.dp))
            when (val state = uiState) {
                SignInUiState.InProgress -> {
                    val loading = stringResource(R.string.loading)
                    CircularProgressIndicator(
                        modifier = Modifier.size(32.dp).semantics { contentDescription = loading },
                    )
                }
                is SignInUiState.Idle ->
                    state.message?.let { message ->
                        Text(
                            text = stringResource(message.textRes()),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                            textAlign = TextAlign.Center,
                        )
                    }
            }
        }
    }
}

private fun SignInMessage.textRes(): Int =
    when (this) {
        SignInMessage.EXPIRED -> R.string.sign_in_expired
        SignInMessage.NO_GOOGLE_ACCOUNT -> R.string.sign_in_no_google_account
        SignInMessage.NO_CONNECTION -> R.string.error_no_connection
        SignInMessage.FAILED -> R.string.sign_in_failed
    }
