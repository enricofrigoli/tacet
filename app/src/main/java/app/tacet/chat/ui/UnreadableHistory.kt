package app.tacet.chat.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.tacet.chat.R

/** Shown instead of the chat when the history cannot be read. Only the user may decide to delete it. */
@Composable
fun UnreadableHistory(onRetry: () -> Unit, onErase: () -> Unit) {
    var isAsking by remember { mutableStateOf(false) }
    Backdrop {
        Column(
            Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically),
        ) {
            Hero(
                R.drawable.ic_warning,
                stringResource(R.string.history_unreadable_title),
                Accent.TERTIARY,
                stringResource(R.string.history_unreadable_note),
            )
            BigButton(stringResource(R.string.history_unreadable_retry), onRetry, Modifier.fillMaxWidth())
            DangerButton(stringResource(R.string.history_erase), { isAsking = true }, Modifier.fillMaxWidth())
        }
    }
    if (isAsking) {
        ConfirmDialog(
            title = stringResource(R.string.history_erase_title),
            note = stringResource(R.string.history_erase_note),
            confirm = stringResource(R.string.delete),
            onConfirm = {
                isAsking = false
                onErase()
            },
            onDismiss = { isAsking = false },
        )
    }
}
