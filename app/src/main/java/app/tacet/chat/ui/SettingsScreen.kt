package app.tacet.chat.ui

import android.Manifest
import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS
import android.provider.Settings.EXTRA_APP_PACKAGE
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.tacet.chat.R
import app.tacet.chat.provider.KeyStatus
import app.tacet.chat.provider.ModelList
import app.tacet.chat.provider.ProviderId
import app.tacet.chat.settings.Brightness
import app.tacet.chat.settings.Settings
import app.tacet.chat.update.UpdateCheck
import app.tacet.chat.vault.KeyPlace
import app.tacet.chat.vault.KeySetup
import app.tacet.chat.vault.StoredKey
import java.time.ZoneId
import kotlinx.coroutines.launch

/** What the user can do on the settings screen, apart from changing [Settings]. */
class SettingsActions(
    val onBack: () -> Unit,
    /** Adds the key of a provider, or replaces it. */
    val onEnterKey: (ProviderId) -> Unit,
    val onRemoveKey: (ProviderId) -> Unit,
    val onCheckPrivacy: () -> Unit,
    /** Asks for a fingerprint or PIN with the given title. */
    val confirm: suspend (String) -> Boolean,
    val onChangeLock: (Boolean) -> Unit,
    /** How many chats would be deleted now if this were the limit. */
    val countOlderThan: (days: Int) -> Int,
    val onExport: () -> Unit,
    val onImport: () -> Unit,
    val onEraseEverything: () -> Unit,
    val onLicences: () -> Unit,
)

@Composable
fun SettingsScreen(
    keys: Map<ProviderId, StoredKey>,
    /** A key that was added or replaced a moment ago. */
    justSaved: KeySetup.Result.Saved?,
    lists: Map<ProviderId, ModelList>,
    isCheckingPrivacy: Boolean,
    updates: UpdateCheck,
    versionName: String,
    settings: Settings,
    onChange: ((Settings) -> Settings) -> Unit,
    actions: SettingsActions,
) {
    PageFrame(stringResource(R.string.settings_title), actions.onBack) {
        VersionSection(updates, versionName, settings, onChange, actions.onLicences)
        KeySection(keys, justSaved, lists, settings, actions)
        PrivacySection(
            account = lists[ProviderId.OPENROUTER],
            hasAccount = ProviderId.OPENROUTER in keys,
            isChecking = isCheckingPrivacy,
            keyPlace = keys.values.firstOrNull()?.sealedBy,
            settings = settings,
            onChange = onChange,
            onCheck = actions.onCheckPrivacy,
        )
        LookSection(settings, onChange)
        LockSection(settings, onChange, actions)
        NotificationSection(settings, onChange)
        ChatsSection(settings, onChange, actions)
        EraseSection(actions.onEraseEverything)
    }
}

@Composable
private fun KeySection(
    keys: Map<ProviderId, StoredKey>,
    justSaved: KeySetup.Result.Saved?,
    lists: Map<ProviderId, ModelList>,
    settings: Settings,
    actions: SettingsActions,
) {
    var toRemove by remember { mutableStateOf<ProviderId?>(null) }
    var toExplain by remember { mutableStateOf<ProviderId?>(null) }
    Group(stringResource(R.string.keys_section)) {
        for (provider in ProviderId.entries) {
            row {
                KeyEntry(
                    provider = provider,
                    key = keys[provider],
                    status = justSaved?.takeIf { it.provider == provider }?.status,
                    list = lists[provider],
                    isAllowed = settings.allows(provider),
                    onExplain = { toExplain = provider },
                    onEnter = { actions.onEnterKey(provider) },
                    onRemove = { toRemove = provider },
                )
            }
        }
    }
    toExplain?.let { ProviderInfo(it, keys[it], onDismiss = { toExplain = null }) }
    toRemove?.let { provider ->
        ConfirmDialog(
            title = stringResource(R.string.key_remove_title, provider.displayName),
            note = stringResource(R.string.key_remove_note, provider.displayName, provider.site),
            confirm = stringResource(R.string.key_remove),
            onConfirm = {
                toRemove = null
                actions.onRemoveKey(provider)
            },
            onDismiss = { toRemove = null },
        )
    }
}

@Composable
private fun KeyEntry(
    provider: ProviderId,
    key: StoredKey?,
    /** What the provider said about a key that was saved a moment ago. */
    status: KeyStatus?,
    list: ModelList?,
    isAllowed: Boolean,
    onExplain: () -> Unit,
    onEnter: () -> Unit,
    onRemove: () -> Unit,
) {
    val note = when {
        key == null -> stringResource(R.string.key_missing)
        isAllowed -> stringResource(R.string.key_ending, key.lastFour)
        else -> stringResource(R.string.key_unused, key.lastFour)
    }
    val buttons = @Composable {
        // The entry about the account shows what is wrong with OpenRouter's list.
        if (list is ModelList.Failed && provider != ProviderId.OPENROUTER) ProblemText(list.problem, provider)
        if (status != null) KeyLimits(status, provider)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TonalButton(stringResource(R.string.key_replace), onEnter)
            TextButton(onRemove) { Text(stringResource(R.string.key_remove)) }
        }
    }
    Entry(
        R.drawable.ic_key, Accent.PRIMARY, provider.displayName, note,
        trailing = {
            InfoButton(stringResource(R.string.info_open, provider.displayName), onExplain)
            if (key == null) {
                FilledTonalIconButton(onEnter, IconButtonDefaults.shapes(), enabled = isAllowed) {
                    Icon(painterResource(R.drawable.ic_add), stringResource(R.string.key_add, provider.displayName))
                }
            }
        },
        below = buttons.takeIf { key != null },
    )
}

@Composable
fun KeyLimits(status: KeyStatus, provider: ProviderId) {
    val limit = status.limit
    SmallNote(
        if (limit == null) {
            stringResource(R.string.key_no_limit, provider.site)
        } else {
            stringResource(R.string.key_limit, formatAmount(status.remaining ?: limit), formatAmount(limit))
        },
    )
    status.expiresAt?.let { formatDay(it, ZoneId.systemDefault(), currentLocale()) }?.let {
        SmallNote(stringResource(R.string.key_expires, it))
    }
}

/** The only place, next to the question marks at the keys, where the app talks about privacy. */
@Composable
private fun PrivacySection(
    account: ModelList?,
    hasAccount: Boolean,
    isChecking: Boolean,
    keyPlace: KeyPlace?,
    settings: Settings,
    onChange: ((Settings) -> Settings) -> Unit,
    onCheck: () -> Unit,
) {
    var showsInfo by remember { mutableStateOf(false) }
    var showsKeyInfo by remember { mutableStateOf(false) }
    Group(stringResource(R.string.privacy_section)) {
        row {
            Entry(
                R.drawable.ic_shield, Accent.SECONDARY,
                stringResource(R.string.privacy_info), stringResource(R.string.privacy_info_note),
                Modifier.clickable { showsInfo = true },
            )
        }
        row {
            Entry(
                R.drawable.ic_key, Accent.SECONDARY,
                stringResource(R.string.master_title), placeOf(keyPlace),
                Modifier.clickable { showsKeyInfo = true },
            )
        }
        row {
            SwitchEntry(
                icon = R.drawable.ic_clock,
                accent = Accent.SECONDARY,
                title = stringResource(R.string.kept_switch),
                note = stringResource(R.string.kept_switch_note),
                isOn = settings.allows30Days,
                onChange = { isOn -> onChange { it.copy(allows30Days = isOn) } },
            )
        }
        if (hasAccount) row { AccountEntry(account, isChecking, onCheck) }
    }
    if (showsInfo) PrivacyInfo(onDismiss = { showsInfo = false })
    if (showsKeyInfo) MasterKeyInfo(keyPlace, onDismiss = { showsKeyInfo = false })
}

/** OpenRouter's own privacy settings, which back up what the app requires in every request. */
@Composable
private fun AccountEntry(list: ModelList?, isChecking: Boolean, onCheck: () -> Unit) {
    val isOff = list is ModelList.Loaded && !list.isAccountStrict
    val note = when {
        isOff -> null
        list is ModelList.Loaded -> R.string.account_strict
        else -> R.string.account_unknown
    }
    Entry(R.drawable.ic_check, Accent.SECONDARY, stringResource(R.string.account), note?.let { stringResource(it) }) {
        if (isOff) Warning(stringResource(R.string.account_open))
        if (list is ModelList.Failed) ProblemText(list.problem, ProviderId.OPENROUTER)
        TonalButton(
            stringResource(if (isChecking) R.string.key_checking else R.string.account_check),
            onCheck,
            isEnabled = !isChecking,
        )
    }
}

@Composable
private fun LookSection(settings: Settings, onChange: ((Settings) -> Settings) -> Unit) {
    Group(stringResource(R.string.look_section)) {
        row {
            Entry(R.drawable.ic_contrast, Accent.TERTIARY, stringResource(R.string.look_brightness)) {
                Choices(
                    options = Brightness.entries,
                    chosen = settings.brightness,
                    label = {
                        stringResource(
                            when (it) {
                                Brightness.SYSTEM -> R.string.look_system
                                Brightness.LIGHT -> R.string.look_light
                                Brightness.DARK -> R.string.look_dark
                            },
                        )
                    },
                    onChoose = { brightness -> onChange { it.copy(brightness = brightness) } },
                )
            }
        }
        row {
            SwitchEntry(
                icon = R.drawable.ic_palette,
                accent = Accent.TERTIARY,
                title = stringResource(R.string.look_wallpaper),
                note = stringResource(R.string.look_wallpaper_note),
                isOn = settings.usesWallpaperColors,
                onChange = { isOn -> onChange { it.copy(usesWallpaperColors = isOn) } },
            )
        }
    }
}

@Composable
private fun LockSection(settings: Settings, onChange: ((Settings) -> Settings) -> Unit, actions: SettingsActions) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val hasScreenLock = onEachReturn { context.getSystemService(KeyguardManager::class.java).isDeviceSecure }
    val title = stringResource(if (settings.isLockOn) R.string.lock_turn_off else R.string.lock_turn_on)

    Group(stringResource(R.string.lock_section)) {
        row {
            SwitchEntry(
                icon = R.drawable.ic_lock,
                accent = Accent.SECONDARY,
                title = stringResource(R.string.lock_switch),
                note = stringResource(if (hasScreenLock) R.string.lock_note else R.string.lock_unavailable),
                isOn = settings.isLockOn && hasScreenLock,
                isEnabled = hasScreenLock,
                // Asking first proves that it works, and keeps others from turning it off.
                onChange = { isOn -> scope.launch { if (actions.confirm(title)) actions.onChangeLock(isOn) } },
            )
        }
        if (settings.isLockOn && hasScreenLock) {
            row {
                Entry(R.drawable.ic_clock, Accent.SECONDARY, stringResource(R.string.lock_after)) {
                    Choices(
                        options = LOCK_AFTER_MINUTES,
                        chosen = settings.lockAfterMinutes,
                        label = { if (it == 0) stringResource(R.string.lock_at_once) else stringResource(R.string.minutes, it) },
                        onChoose = { minutes -> onChange { it.copy(lockAfterMinutes = minutes) } },
                    )
                }
            }
        }
        row {
            SwitchEntry(
                icon = R.drawable.ic_hide,
                accent = Accent.SECONDARY,
                title = stringResource(R.string.screenshots_switch),
                note = stringResource(R.string.screenshots_note),
                isOn = settings.blocksScreenshots,
                onChange = { isOn -> onChange { it.copy(blocksScreenshots = isOn) } },
            )
        }
    }
}

/** The app asks Android for the permission only here, when the user wants notifications. */
@Composable
private fun NotificationSection(settings: Settings, onChange: ((Settings) -> Settings) -> Unit) {
    val context = LocalContext.current
    var wasRefused by remember { mutableStateOf(false) }
    val isAllowed = onEachReturn { context.allowsNotifications() }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted ->
        wasRefused = !isGranted
        if (isGranted) onChange { it.copy(announcesReplies = true) }
    }

    Group(stringResource(R.string.notices_section)) {
        row {
            SwitchEntry(
                icon = R.drawable.ic_bell,
                accent = Accent.PRIMARY,
                title = stringResource(R.string.notices_switch),
                note = stringResource(R.string.notices_note),
                isOn = settings.announcesReplies && isAllowed,
                onChange = { isOn ->
                    if (isOn && !context.allowsNotifications()) {
                        request.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        onChange { it.copy(announcesReplies = isOn) }
                    }
                },
            )
        }
        if (wasRefused && !isAllowed) {
            row {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Warning(stringResource(R.string.notices_refused))
                    TonalButton(
                        stringResource(R.string.notices_open_android),
                        onClick = {
                            val intent = Intent(ACTION_APP_NOTIFICATION_SETTINGS)
                            context.startActivity(intent.putExtra(EXTRA_APP_PACKAGE, context.packageName))
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun ChatsSection(settings: Settings, onChange: ((Settings) -> Settings) -> Unit, actions: SettingsActions) {
    // The limit that waits for a confirmation, because it would delete chats right away.
    var toConfirm by remember { mutableStateOf<Int?>(null) }
    fun set(days: Int?) = onChange { it.copy(deleteAfterDays = days) }

    Group(stringResource(R.string.chats_section)) {
        row {
            Entry(
                R.drawable.ic_delete, Accent.TERTIARY,
                stringResource(R.string.delete_after), stringResource(R.string.delete_after_note),
            ) {
                Choices(
                    options = DELETE_AFTER_DAYS,
                    chosen = settings.deleteAfterDays,
                    label = { if (it == null) stringResource(R.string.delete_never) else stringResource(R.string.days, it) },
                    onChoose = { days -> if (days != null && actions.countOlderThan(days) > 0) toConfirm = days else set(days) },
                )
            }
        }
        row {
            Entry(R.drawable.ic_export, Accent.SECONDARY, stringResource(R.string.backup), stringResource(R.string.backup_note)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TonalButton(stringResource(R.string.export_start), actions.onExport, icon = R.drawable.ic_export)
                    TonalButton(stringResource(R.string.import_start), actions.onImport, icon = R.drawable.ic_import)
                }
            }
        }
    }
    toConfirm?.let { days ->
        val count = actions.countOlderThan(days)
        ConfirmDialog(
            title = stringResource(R.string.delete_after_title),
            note = pluralStringResource(R.plurals.delete_after_confirm, count, count, days),
            confirm = stringResource(R.string.delete),
            onConfirm = {
                toConfirm = null
                set(days)
            },
            onDismiss = { toConfirm = null },
        )
    }
}

@Composable
private fun EraseSection(onErase: () -> Unit) {
    var isAsking by remember { mutableStateOf(false) }
    Group(stringResource(R.string.erase_section)) {
        row {
            Entry(R.drawable.ic_warning, Accent.TERTIARY, stringResource(R.string.erase_title_short), stringResource(R.string.erase_note)) {
                DangerButton(stringResource(R.string.erase), { isAsking = true })
            }
        }
    }
    if (isAsking) {
        ConfirmDialog(
            title = stringResource(R.string.erase_title),
            note = stringResource(R.string.erase_confirm_note),
            confirm = stringResource(R.string.erase),
            onConfirm = {
                isAsking = false
                onErase()
            },
            onDismiss = { isAsking = false },
        )
    }
}

/** Reads something that the user can change in Android's own settings, so it is read again on every return. */
@Composable
private fun onEachReturn(read: () -> Boolean): Boolean {
    var value by remember { mutableStateOf(read()) }
    LifecycleResumeEffect(Unit) {
        value = read()
        onPauseOrDispose { }
    }
    return value
}

private fun Context.allowsNotifications() =
    getSystemService(NotificationManager::class.java).areNotificationsEnabled()

private val LOCK_AFTER_MINUTES = listOf(0, 1, 5, 15)
private val DELETE_AFTER_DAYS = listOf(null, 7, 30, 90)
