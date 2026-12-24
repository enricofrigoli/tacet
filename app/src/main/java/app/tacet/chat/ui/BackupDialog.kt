package app.tacet.chat.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import app.tacet.chat.R
import app.tacet.chat.history.Backups
import app.tacet.chat.history.Backups.Step
import app.tacet.chat.history.MIN_PASSPHRASE

/** Leads through an export or import after the user chose a file. */
@Composable
fun BackupDialog(backups: Backups, deleteAfterDays: Int?) {
    when (val step = backups.step) {
        null -> Unit
        is Step.NeedsPassphrase -> PassphraseDialog(step, deleteAfterDays, backups::start, backups::close)
        is Step.Working -> Message(
            title = stringResource(if (step.isExport) R.string.export_title else R.string.import_title),
            text = stringResource(if (step.isExport) R.string.export_working else R.string.import_working),
            onClose = null,
        )
        Step.Exported -> Message(
            title = stringResource(R.string.export_done_title),
            text = stringResource(R.string.export_done),
            onClose = backups::close,
        )
        is Step.Finished -> {
            val (added, skipped) = step.result
            val text = listOfNotNull(
                pluralStringResource(R.plurals.import_added, added, added),
                pluralStringResource(R.plurals.import_skipped, skipped, skipped).takeIf { skipped > 0 },
            )
            Message(stringResource(R.string.import_done_title), text.joinToString(" "), backups::close)
        }
        is Step.Failed -> Message(
            title = stringResource(if (step.isExport) R.string.export_title else R.string.import_title),
            text = stringResource(
                when {
                    step.needsNewerApp -> R.string.import_newer
                    step.isExport -> R.string.export_failed
                    else -> R.string.import_failed
                },
            ),
            onClose = backups::close,
        )
    }
}

@Composable
private fun PassphraseDialog(
    step: Step.NeedsPassphrase,
    deleteAfterDays: Int?,
    onStart: (String) -> Unit,
    onCancel: () -> Unit,
) {
    // Plain remember on purpose: rememberSaveable would hand the passphrase to the system.
    var passphrase by remember { mutableStateOf("") }
    var repeated by remember { mutableStateOf("") }
    // One switch for both fields, so that they can be compared.
    var isShown by remember { mutableStateOf(false) }
    val isLongEnough = passphrase.length >= MIN_PASSPHRASE
    val isReady = if (step.isExport) isLongEnough && passphrase == repeated else passphrase.isNotEmpty()

    AlertDialog(
        onDismissRequest = { },
        icon = { IconBadge(if (step.isExport) R.drawable.ic_export else R.drawable.ic_import, Accent.SECONDARY, size = 48.dp) },
        title = { Text(stringResource(if (step.isExport) R.string.export_title else R.string.import_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(if (step.isExport) R.string.export_note else R.string.import_note))
                if (!step.isExport && deleteAfterDays != null) {
                    Text(stringResource(R.string.import_auto_delete, deleteAfterDays))
                }
                PassphraseField(passphrase, R.string.passphrase, isShown, { isShown = it }) { passphrase = it }
                if (step.isExport) {
                    PassphraseField(repeated, R.string.passphrase_again, isShown, { isShown = it }) { repeated = it }
                    if (!isLongEnough) {
                        SmallNote(stringResource(R.string.passphrase_length, MIN_PASSPHRASE))
                    } else if (repeated.isNotEmpty() && !passphrase.startsWith(repeated)) {
                        ErrorText(stringResource(R.string.passphrase_different))
                    }
                }
                if (step.wasWrong && passphrase.isEmpty()) ErrorText(stringResource(R.string.import_wrong))
            }
        },
        confirmButton = {
            TonalButton(
                stringResource(if (step.isExport) R.string.export_start else R.string.import_start),
                { onStart(passphrase) },
                isEnabled = isReady,
            )
        },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun PassphraseField(
    value: String,
    label: Int,
    isShown: Boolean,
    onShow: (Boolean) -> Unit,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(stringResource(label)) },
        singleLine = true,
        shape = RoundedCornerShape(16.dp),
        visualTransformation = if (isShown) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            IconButton(onClick = { onShow(!isShown) }) {
                Icon(
                    painterResource(if (isShown) R.drawable.ic_hide else R.drawable.ic_show),
                    stringResource(if (isShown) R.string.passphrase_hide else R.string.passphrase_show),
                )
            }
        },
        // Still a password for the keyboard, so it suggests nothing and remembers nothing.
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Message(title: String, text: String, onClose: (() -> Unit)?) {
    AlertDialog(
        onDismissRequest = { onClose?.invoke() },
        // Without a way to close it, the message says that the work is still going on.
        icon = if (onClose == null) {
            { LoadingIndicator() }
        } else {
            null
        },
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            if (onClose != null) TextButton(onClick = onClose) { Text(stringResource(R.string.close)) }
        },
    )
}
