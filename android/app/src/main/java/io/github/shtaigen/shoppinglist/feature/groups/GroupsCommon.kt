package io.github.shtaigen.shoppinglist.feature.groups

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.shtaigen.shoppinglist.R
import io.github.shtaigen.shoppinglist.data.groups.GroupRole

/** A load error with "Retry", shared by "My groups" and the group screen (ADR-012 step 2b). */
@Composable
internal fun ErrorWithRetry(kind: LoadError, onRetry: () -> Unit) {
    Column(
        modifier = Modifier.padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = stringResource(kind.textRes()),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        Button(onClick = onRetry) { Text(stringResource(R.string.action_retry)) }
    }
}

@StringRes
internal fun GroupRole.textRes(): Int =
    when (this) {
        GroupRole.ADMIN -> R.string.role_admin
        GroupRole.MEMBER -> R.string.role_member
    }

@StringRes
internal fun LoadError.textRes(): Int =
    when (this) {
        LoadError.UNAVAILABLE -> R.string.error_server_unavailable
        LoadError.NO_CONNECTION -> R.string.error_no_connection
        LoadError.OTHER -> R.string.error_general
    }

/**
 * Wraps a person's name in FSI U+2068 ... PDI U+2069 before it goes into a sentence, so a Hebrew name in
 * Russian or English text, and the reverse, keeps its own direction (ADR-013, ADR-012 step 2c-1).
 */
internal fun isolated(name: String): String = buildString {
    // Built from code points, not literals: lint BidiSpoofing rejects bidi controls in source text.
    append(Char(FIRST_STRONG_ISOLATE))
    append(name)
    append(Char(POP_DIRECTIONAL_ISOLATE))
}

private const val FIRST_STRONG_ISOLATE = 0x2068
private const val POP_DIRECTIONAL_ISOLATE = 0x2069
