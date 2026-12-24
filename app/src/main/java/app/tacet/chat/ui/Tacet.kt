package app.tacet.chat.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.tacet.chat.AppParts
import app.tacet.chat.chat.ChatEngine
import app.tacet.chat.provider.ProviderId
import app.tacet.chat.settings.Settings
import app.tacet.chat.vault.KeySetup

enum class Page { CHAT, SETTINGS, NEW_KEY, USAGE, PROVIDER_USAGE, LICENCES }

/** Shows the key screen until a key is stored, then the chat. [confirm] asks for a fingerprint or PIN. */
@Composable
fun Tacet(
    parts: AppParts,
    settings: Settings,
    confirm: suspend (String) -> Boolean,
    onExport: () -> Unit,
    onImport: () -> Unit,
    onChooseImages: () -> Unit,
    onChooseDocuments: () -> Unit,
    onSavePdf: (Printout) -> Unit,
) {
    val chatModel = viewModel { ChatViewModel(parts.chat, parts.prompts, parts.pictures, parts.documents) }
    val keyModel = viewModel { KeyViewModel(parts.keys, parts.keySetup, onChanged = chatModel::loadModels) }
    val usageModel = viewModel { UsageViewModel(parts.usageLog, parts.keyWatch) }
    val report by usageModel.report.collectAsStateWithLifecycle()
    val unknownUse = report?.toWarnAbout(settings.knownUse) ?: 0.0
    val stored by keyModel.stored.collectAsStateWithLifecycle()
    val history by chatModel.history.collectAsStateWithLifecycle()
    val models by chatModel.models.collectAsStateWithLifecycle()
    val justSaved = keyModel.result as? KeySetup.Result.Saved

    LaunchedEffect(justSaved) {
        if (justSaved != null && chatModel.page == Page.NEW_KEY) chatModel.page = Page.SETTINGS
    }

    // At every start and return, but at most once an hour, the app looks for use of the key that it did not cause.
    LifecycleResumeEffect(history, stored?.get(ProviderId.OPENROUTER)) {
        if (history == ChatEngine.History.READY) usageModel.checkIfOld()
        onPauseOrDispose { }
    }

    LaunchedEffect(parts.incoming.waiting, history, stored.isNullOrEmpty()) {
        if (history == ChatEngine.History.READY && !stored.isNullOrEmpty()) parts.incoming.take()?.let(chatModel::receive)
    }

    fun enterKey(provider: ProviderId) {
        keyModel.choose(provider)
        chatModel.page = Page.NEW_KEY
    }

    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxSize(), color = colors.forChat().background, contentColor = colors.onSurface) {
        val keys = stored
        when {
            keys == null -> Unit
            keys.isEmpty() -> KeyScreen(
                provider = keyModel.provider,
                isChecking = keyModel.isChecking,
                result = keyModel.result,
                onSave = keyModel::save,
                offered = ProviderId.entries.filter { settings.allows(it) },
                onChoose = keyModel::choose,
            )
            history == ChatEngine.History.OPENING -> Unit
            history == ChatEngine.History.UNREADABLE ->
                UnreadableHistory(chatModel::openHistory, chatModel::eraseHistory)
            chatModel.page == Page.CHAT -> ChatScreen(
                chatModel,
                onSettings = { chatModel.page = Page.SETTINGS },
                onUsage = { chatModel.page = Page.USAGE },
                hasWarning = unknownUse > 0,
                onChooseImages = onChooseImages,
                onChooseDocuments = onChooseDocuments,
                onSavePdf = onSavePdf,
            )
            chatModel.page == Page.USAGE -> UsageScreen(
                usageModel, keys.keys, unknownUse,
                onBack = { chatModel.page = Page.CHAT },
                onOpen = { provider ->
                    usageModel.provider = provider
                    chatModel.page = Page.PROVIDER_USAGE
                },
            )
            chatModel.page == Page.PROVIDER_USAGE -> ProviderUsageScreen(
                usageModel, hasKey = usageModel.provider in keys, unknownUse,
                onBack = { chatModel.page = Page.USAGE },
                onKnown = { seen -> parts.settings.change { it.copy(knownUse = seen.asKnown) } },
                onReplaceKey = { enterKey(ProviderId.OPENROUTER) },
            )
            chatModel.page == Page.NEW_KEY -> KeyScreen(
                provider = keyModel.provider,
                isChecking = keyModel.isChecking,
                result = keyModel.result,
                onSave = keyModel::save,
                isReplacing = keyModel.provider in keys,
                onBack = { chatModel.page = Page.SETTINGS },
            )
            chatModel.page == Page.LICENCES -> LicencesScreen(onBack = { chatModel.page = Page.SETTINGS })
            else -> SettingsScreen(
                keys = keys,
                justSaved = justSaved,
                lists = models,
                isCheckingPrivacy = chatModel.isLoadingModels,
                updates = parts.updates,
                versionName = parts.versionName,
                settings = settings,
                onChange = parts.settings::change,
                actions = SettingsActions(
                    onBack = { chatModel.page = Page.CHAT },
                    onEnterKey = ::enterKey,
                    onRemoveKey = { provider ->
                        // Without any key, the app starts again with the key screen and then the chat.
                        if (keys.size == 1) chatModel.page = Page.CHAT
                        chatModel.stopAll()
                        keyModel.remove(provider)
                    },
                    onCheckPrivacy = chatModel::loadModels,
                    confirm = confirm,
                    onChangeLock = { isOn ->
                        // The user has just proved who they are, so the new lock starts open.
                        parts.lock.open()
                        parts.settings.change { it.copy(isLockOn = isOn) }
                    },
                    countOlderThan = chatModel::countOlderThan,
                    onExport = onExport,
                    onImport = onImport,
                    onEraseEverything = {
                        chatModel.page = Page.CHAT
                        keyModel.clearResult()
                        parts.eraseEverything()
                    },
                    onLicences = { chatModel.page = Page.LICENCES },
                ),
            )
        }
    }
    UpdateDialog(parts.updates, parts.versionName, settings, parts.settings::change)
    if (history == ChatEngine.History.READY) BackupDialog(parts.backups, settings.deleteAfterDays)
}
