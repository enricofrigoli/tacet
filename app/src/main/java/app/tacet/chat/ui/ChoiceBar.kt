package app.tacet.chat.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.tacet.chat.R
import app.tacet.chat.chat.Instructions
import app.tacet.chat.chat.ModelChoice
import app.tacet.chat.provider.ModelList
import app.tacet.chat.provider.Privacy
import app.tacet.chat.provider.ProviderId

/** Model, thinking effort and instructions, right at the message box, because they decide what the next reply costs. */
@Composable
fun ChoiceBar(
    lists: Map<ProviderId, ModelList>,
    choice: ModelChoice,
    recent: List<ModelChoice>,
    needsSight: Boolean,
    searchesWeb: Boolean,
    onStopSearching: () -> Unit,
    instructions: Instructions?,
    onOpen: () -> Unit,
    onChoose: (ModelChoice) -> Unit,
    onReload: () -> Unit,
    onInstructions: () -> Unit,
) {
    var showModels by rememberSaveable { mutableStateOf(false) }
    val model = lists[choice.provider].find(choice.model)
    val openModels = {
        onOpen()
        showModels = true
    }

    Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        if (searchesWeb) {
            ChoiceChip(R.drawable.ic_web, text = null, description = stringResource(R.string.web_search_stop), onClick = onStopSearching)
        }
        if (instructions != null) {
            // First and small, so that a long model name cannot push it out of sight.
            val name = stringResource(R.string.instructions_chip, instructions.name)
            ChoiceChip(R.drawable.ic_instructions, text = null, description = name, onClick = onInstructions)
        }
        ChoiceChip(R.drawable.ic_model, shortModelName(model?.name ?: choice.model), onClick = openModels)
        if (model == null || model.efforts.isNotEmpty()) {
            val level = choice.effort ?: model?.defaultEffort
            val effort = effortName(level)
            ChoiceChip(
                icon = R.drawable.ic_thinking,
                // "Default" says nothing that is worth the space.
                text = effort.takeIf { level != null },
                description = stringResource(R.string.effort_chip, effort),
                onClick = openModels,
            )
        }
    }

    if (showModels) ModelSheet(lists, choice, recent, needsSight, searchesWeb, onChoose, onReload, onDismiss = { showModels = false })
}

@Composable
private fun ChoiceChip(
    icon: Int,
    text: String?,
    description: String? = null,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = LocalChatColors.current.chip,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Row(
            Modifier.padding(start = 10.dp, end = if (text == null) 10.dp else 14.dp, top = 8.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(icon), description, Modifier.size(18.dp))
            if (text != null) Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1)
        }
    }
}

/** Asks before a chat goes to a provider that keeps it, because every request contains the whole chat. */
@Composable
fun LessPrivateDialog(provider: ProviderId, onContinue: () -> Unit, onStartNew: (() -> Unit)?, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { IconBadge(R.drawable.ic_clock, Accent.TERTIARY, size = 48.dp) },
        title = { Text(stringResource(R.string.move_title, provider.displayName)) },
        text = {
            val keepsIt = provider.privacy == Privacy.KEPT_30_DAYS
            Text(stringResource(if (keepsIt) R.string.move_note else R.string.move_note_readable, provider.displayName))
        },
        confirmButton = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (onStartNew != null) {
                    TonalButton(stringResource(R.string.move_new), onStartNew, Modifier.fillMaxWidth(), R.drawable.ic_add)
                }
                TextButton(onContinue, Modifier.fillMaxWidth()) { Text(stringResource(R.string.move_continue)) }
                TextButton(onDismiss, Modifier.fillMaxWidth()) { Text(stringResource(R.string.cancel)) }
            }
        },
    )
}
