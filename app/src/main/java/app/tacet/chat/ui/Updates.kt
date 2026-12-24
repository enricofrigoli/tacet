package app.tacet.chat.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.tacet.chat.R
import app.tacet.chat.settings.Settings
import app.tacet.chat.update.Release
import app.tacet.chat.update.UpdateCheck
import app.tacet.chat.update.UpdateCheck.State
import java.time.ZoneId
import kotlinx.coroutines.launch

/** Tells the user once about a new version. After "Later", only the settings show it. */
@Composable
fun UpdateDialog(updates: UpdateCheck, versionName: String, settings: Settings, onChange: ((Settings) -> Settings) -> Unit) {
    val release = updates.toAnnounce(settings) ?: return
    val browser = LocalUriHandler.current
    fun postpone() = onChange { it.copy(postponed = release.version) }
    AlertDialog(
        onDismissRequest = ::postpone,
        icon = { IconBadge(R.drawable.ic_logo, Accent.PRIMARY, size = 48.dp) },
        title = { Text(stringResource(R.string.update_title, release.version.toString())) },
        text = { Text(stringResource(R.string.update_note, versionName)) },
        confirmButton = {
            TonalButton(
                stringResource(R.string.update_download),
                onClick = {
                    postpone()
                    browser.download(release)
                },
            )
        },
        dismissButton = { TextButton(onClick = ::postpone) { Text(stringResource(R.string.update_later)) } },
    )
}

/** The first thing in the settings: which version this is, and whether there is a newer one. */
@Composable
fun VersionSection(
    updates: UpdateCheck,
    versionName: String,
    settings: Settings,
    onChange: ((Settings) -> Settings) -> Unit,
    onLicences: () -> Unit,
) {
    val state by updates.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val browser = LocalUriHandler.current
    val release = updates.updateIn(settings)
    val note = when {
        state == State.CHECKING -> stringResource(R.string.update_checking)
        state == State.FAILED -> stringResource(R.string.update_failed)
        release != null -> stringResource(R.string.update_found, release.version.toString())
        settings.lastUpdateCheck == 0L -> stringResource(R.string.update_never)
        else -> stringResource(R.string.update_none, formatMoment(settings.lastUpdateCheck, ZoneId.systemDefault(), currentLocale()))
    }
    Group(title = null) {
        row {
            Entry(R.drawable.ic_logo, Accent.PRIMARY, stringResource(R.string.version, versionName), note) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (release != null) {
                        TonalButton(stringResource(R.string.update_download), { browser.download(release) }, icon = R.drawable.ic_import)
                    }
                    TonalButton(
                        stringResource(R.string.update_check),
                        { scope.launch { updates.check() } },
                        isEnabled = state != State.CHECKING,
                    )
                }
            }
        }
        row {
            SwitchEntry(
                icon = R.drawable.ic_refresh,
                accent = Accent.PRIMARY,
                title = stringResource(R.string.update_switch),
                note = stringResource(R.string.update_switch_note),
                isOn = settings.checksForUpdates,
                onChange = { isOn -> onChange { it.copy(checksForUpdates = isOn) } },
            )
        }
        row {
            Entry(
                R.drawable.ic_document, Accent.PRIMARY, stringResource(R.string.licences_title), stringResource(R.string.licences_note),
                Modifier.clickable(onClick = onLicences),
            )
        }
    }
}

private fun UriHandler.download(release: Release) = try {
    openUri(release.download)
} catch (_: IllegalArgumentException) {
    // There is no browser on this phone.
}
