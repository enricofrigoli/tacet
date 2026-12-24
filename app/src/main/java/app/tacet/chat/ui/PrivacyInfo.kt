package app.tacet.chat.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.tacet.chat.R
import app.tacet.chat.provider.ProviderId
import app.tacet.chat.vault.KeyPlace
import app.tacet.chat.vault.StoredKey

// The app explains privacy only here, when the user asks for it. The other screens stay free of it.

/** What one provider does with chats, and what happens to its [key]. */
@Composable
fun ProviderInfo(provider: ProviderId, key: StoredKey?, onDismiss: () -> Unit) {
    InfoDialog(provider.displayName, onDismiss) {
        Text(handlingBy(provider))
        Text(stringResource(R.string.info_key, provider.host))
        if (key != null) {
            Text(
                stringResource(
                    when (key.sealedBy) {
                        KeyPlace.SECURITY_CHIP -> R.string.info_sealed_chip
                        KeyPlace.SECURE_PROCESSOR -> R.string.info_sealed_processor
                        KeyPlace.PROCESSOR_NOT_CHIP -> R.string.info_sealed_not_chip
                        KeyPlace.SOFTWARE -> R.string.info_sealed_software
                        null -> R.string.info_sealed_unknown
                    },
                ),
            )
        }
    }
}

/** What happens to chats on the phone and at every provider. */
@Composable
fun PrivacyInfo(onDismiss: () -> Unit) {
    InfoDialog(stringResource(R.string.privacy_info), onDismiss) {
        Part(stringResource(R.string.info_phone_title), stringResource(R.string.info_phone))
        for (provider in ProviderId.entries) Part(provider.displayName, handlingBy(provider))
        Part(stringResource(R.string.web_search), stringResource(R.string.info_web))
        Part(stringResource(R.string.info_updates_title), stringResource(R.string.info_updates))
    }
}

/** Where the master key is on this phone. */
@Composable
fun placeOf(place: KeyPlace?): String = stringResource(
    when (place) {
        KeyPlace.SECURITY_CHIP -> R.string.master_chip
        KeyPlace.SECURE_PROCESSOR -> R.string.master_processor
        KeyPlace.PROCESSOR_NOT_CHIP -> R.string.master_not_chip
        KeyPlace.SOFTWARE -> R.string.master_software
        null -> R.string.master_unknown
    },
)

/** Every phone gets the whole explanation, so that the user can tell what their own case means. */
@Composable
fun MasterKeyInfo(place: KeyPlace?, onDismiss: () -> Unit) {
    InfoDialog(stringResource(R.string.master_title), onDismiss) {
        Text(stringResource(R.string.master_info))
        Part(stringResource(R.string.master_this_phone), placeOf(place))
        Part(stringResource(R.string.master_with_chip_title), stringResource(R.string.master_with_chip))
        Part(stringResource(R.string.master_without_chip_title), stringResource(R.string.master_without_chip))
        Part(stringResource(R.string.master_broken_chip_title), stringResource(R.string.master_broken_chip))
    }
}

@Composable
private fun handlingBy(provider: ProviderId): String = when (provider) {
    ProviderId.OPENROUTER -> stringResource(R.string.info_openrouter)
    ProviderId.TINFOIL -> stringResource(R.string.info_tinfoil)
    ProviderId.ANTHROPIC, ProviderId.OPENAI -> stringResource(R.string.info_kept, provider.displayName)
}

@Composable
private fun Part(title: String, text: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            title,
            Modifier.semantics { heading() },
            color = MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.titleSmall,
        )
        Text(text)
    }
}

/** Explains something that the user has asked about. */
@Composable
fun InfoDialog(title: String, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(16.dp)) { content() }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    )
}
