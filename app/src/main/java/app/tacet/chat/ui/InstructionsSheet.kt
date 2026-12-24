package app.tacet.chat.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.tacet.chat.R
import app.tacet.chat.chat.Instructions
import app.tacet.chat.chat.SavedPrompt
import app.tacet.chat.chat.titleFor

/** Chooses what the model should keep in mind in the open chat, and changes the saved prompts. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InstructionsSheet(model: ChatViewModel, chosen: Instructions?, onDismiss: () -> Unit) {
    val prompts by model.prompts.collectAsStateWithLifecycle()
    var isWriting by remember { mutableStateOf(false) }
    var changed by remember { mutableStateOf<SavedPrompt?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.forChat().background,
    ) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (isWriting) {
                PromptForm(model, changed, onDone = { isWriting = false })
            } else {
                SheetTitle(stringResource(R.string.instructions_title), stringResource(R.string.instructions_note))
                fun choose(instructions: Instructions?) {
                    model.instruct(instructions)
                    onDismiss()
                }
                Group(title = null) {
                    row { PromptRow(stringResource(R.string.instructions_none), null, chosen == null, { choose(null) }) }
                    // The chat keeps its copy when the saved prompt was changed or deleted.
                    if (chosen != null && prompts.none { it.instructions == chosen }) {
                        row { PromptRow(chosen.name, chosen.text, isChosen = true, onChoose = onDismiss) }
                    }
                    for (prompt in prompts) row {
                        val (name, text) = prompt.instructions
                        PromptRow(name, text, prompt.instructions == chosen, { choose(prompt.instructions) }) {
                            changed = prompt
                            isWriting = true
                        }
                    }
                }
                TonalButton(
                    stringResource(R.string.instructions_new),
                    {
                        changed = null
                        isWriting = true
                    },
                    Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    R.drawable.ic_add,
                )
            }
        }
    }
}

@Composable
private fun PromptRow(name: String, text: String?, isChosen: Boolean, onChoose: () -> Unit, onEdit: (() -> Unit)? = null) {
    Row(
        Modifier.selectable(isChosen, role = Role.RadioButton, onClick = onChoose).padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(isChosen, onClick = null)
        Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
            Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // Without a name of its own, a prompt is named by its first words.
            if (text != null && text != name) {
                Text(
                    text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (onEdit != null) {
            IconButton(onEdit, IconButtonDefaults.shapes()) {
                Icon(painterResource(R.drawable.ic_edit), stringResource(R.string.instructions_edit, name), Modifier.size(20.dp))
            }
        }
    }
}

/** Writes a new prompt or changes [old]. */
@Composable
private fun PromptForm(model: ChatViewModel, old: SavedPrompt?, onDone: () -> Unit) {
    // Plain remember on purpose: rememberSaveable would hand the text to the system.
    var name by remember { mutableStateOf(old?.instructions?.name.orEmpty()) }
    var text by remember { mutableStateOf(old?.instructions?.text.orEmpty()) }
    val chat by model.chat.collectAsStateWithLifecycle()
    var hasFailed by remember { mutableStateOf(false) }
    fun finish(worked: Boolean) = if (worked) onDone() else hasFailed = true

    SheetTitle(old?.instructions?.name ?: stringResource(R.string.instructions_new), stringResource(R.string.instructions_text))
    OutlinedTextField(
        text, { text = it }, Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.instructions_title)) },
        minLines = 5,
        maxLines = 12,
        shape = RoundedCornerShape(20.dp),
    )
    OutlinedTextField(
        name, { name = it }, Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.instructions_name)) },
        singleLine = true,
        shape = RoundedCornerShape(20.dp),
    )
    if (hasFailed) Warning(stringResource(R.string.instructions_not_saved))
    BigButton(
        stringResource(if (old == null && chat.isTemporary) R.string.instructions_use else R.string.instructions_save),
        { model.savePrompt(old, Instructions(name.trim().ifEmpty { titleFor(text) }, text.trim()), ::finish) },
        Modifier.fillMaxWidth(),
        isEnabled = text.isNotBlank(),
    )
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
        if (old != null) DangerButton(stringResource(R.string.delete), { model.deletePrompt(old, ::finish) })
        TextButton(onDone) { Text(stringResource(R.string.cancel)) }
    }
}
