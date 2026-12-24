package app.tacet.chat.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.tacet.chat.R
import app.tacet.chat.provider.ProviderId
import app.tacet.chat.vault.KeySetup

/** On the first start there is no way [onBack], and the user chooses one of the [offered] providers. */
@Composable
fun KeyScreen(
    provider: ProviderId,
    isChecking: Boolean,
    result: KeySetup.Result?,
    onSave: (String) -> Unit,
    isReplacing: Boolean = false,
    offered: List<ProviderId> = emptyList(),
    onChoose: (ProviderId) -> Unit = {},
    onBack: (() -> Unit)? = null,
) {
    BackHandler(enabled = onBack != null) { onBack?.invoke() }
    // Plain remember on purpose: rememberSaveable would hand the key to the system.
    var typed by remember { mutableStateOf("") }

    var showsInfo by remember { mutableStateOf(false) }

    Backdrop {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically),
        ) {
            Hero(
                icon = R.drawable.ic_key,
                title = stringResource(if (isReplacing) R.string.key_replace_title else R.string.key_title, provider.displayName),
                accent = Accent.PRIMARY,
                note = stringResource(if (isReplacing) R.string.key_replace_note else hintFor(provider), provider.displayName),
            )
            if (offered.size > 1) {
                WrappingChoices(offered, provider, label = { it.displayName }, onChoose, Alignment.CenterHorizontally)
            }
            OutlinedTextField(
                value = typed,
                onValueChange = { typed = it },
                modifier = Modifier.fillMaxWidth(),
                enabled = !isChecking,
                label = { Text(stringResource(R.string.key_label)) },
                trailingIcon = { InfoButton(stringResource(R.string.info_open, provider.displayName)) { showsInfo = true } },
                singleLine = true,
                shape = RoundedCornerShape(20.dp),
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            )
            when (result) {
                null, is KeySetup.Result.Saved -> Unit
                KeySetup.Result.WrongFormat -> Warning(
                    stringResource(R.string.key_error_format, provider.displayName, provider.keyStart),
                )
                KeySetup.Result.AdminKey -> Warning(stringResource(R.string.key_error_admin))
                KeySetup.Result.NotStored -> Warning(stringResource(R.string.key_error_storage))
                is KeySetup.Result.Refused -> ProblemText(result.problem, provider)
            }
            BigButton(
                stringResource(if (isChecking) R.string.key_checking else R.string.key_save),
                { onSave(typed) },
                Modifier.fillMaxWidth(),
                isEnabled = typed.isNotBlank() && !isChecking,
            )
            if (onBack != null) {
                TonalButton(stringResource(R.string.cancel), onBack, Modifier.fillMaxWidth().heightIn(min = 48.dp))
            }
            SmallNote(stringResource(R.string.key_clipboard))
        }
    }
    if (showsInfo) ProviderInfo(provider, key = null, onDismiss = { showsInfo = false })
}

/** What to look out for when creating the key. */
private fun hintFor(provider: ProviderId) = when (provider) {
    ProviderId.OPENROUTER -> R.string.key_hint_openrouter
    ProviderId.TINFOIL -> R.string.key_hint_tinfoil
    ProviderId.ANTHROPIC -> R.string.key_hint_anthropic
    ProviderId.OPENAI -> R.string.key_hint_openai
}
