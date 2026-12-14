package io.github.shtaigen.shoppinglist.feature.groups

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.shtaigen.shoppinglist.R

/** FR-04: the name with the BR-16 client rules; "Create" is disabled while the name is not valid. */
@Composable
fun CreateGroupDialog(
    state: CreateGroupUiState.Editing,
    onNameChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.create_group)) },
        text = {
            Column {
                OutlinedTextField(
                    value = state.name,
                    onValueChange = onNameChange,
                    label = { Text(stringResource(R.string.create_group_name_label)) },
                    singleLine = true,
                    enabled = !state.inProgress,
                    isError = state.check == NameCheck.TOO_LONG,
                    supportingText = {
                        // Digits only; the count is in code points of the stripped name (BR-16).
                        Text("${state.length}/${GroupName.MAX_CODE_POINTS}")
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                val message =
                    when {
                        state.check == NameCheck.TOO_LONG -> R.string.create_group_name_too_long
                        else -> state.error?.textRes()
                    }
                message?.let {
                    Text(
                        text = stringResource(it),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = state.canCreate) {
                Text(stringResource(R.string.action_create))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !state.inProgress) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

private fun CreateError.textRes(): Int =
    when (this) {
        CreateError.NAME_INVALID -> R.string.create_group_name_invalid
        CreateError.UNAVAILABLE -> R.string.error_server_unavailable
        CreateError.NO_CONNECTION -> R.string.error_no_connection
        CreateError.OTHER -> R.string.error_general
    }
