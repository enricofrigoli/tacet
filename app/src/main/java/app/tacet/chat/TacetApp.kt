package app.tacet.chat

import android.app.Application
import android.app.KeyguardManager
import android.app.UiModeManager
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.emptyPreferences
import app.tacet.chat.background.BackgroundReplies
import app.tacet.chat.chat.ChatEngine
import app.tacet.chat.chat.ModelChoice
import app.tacet.chat.chat.PromptStore
import app.tacet.chat.document.DocumentReader
import app.tacet.chat.history.Backups
import app.tacet.chat.history.ChatDatabase
import app.tacet.chat.picture.PictureReader
import app.tacet.chat.provider.KeyedHttp
import app.tacet.chat.provider.LlmProvider
import app.tacet.chat.provider.ProviderId
import app.tacet.chat.provider.Providers
import app.tacet.chat.provider.direct.AnthropicApi
import app.tacet.chat.provider.direct.DirectClient
import app.tacet.chat.provider.direct.OpenAiApi
import app.tacet.chat.provider.direct.PublicModels
import app.tacet.chat.provider.direct.TinfoilApi
import app.tacet.chat.provider.direct.TinfoilServer
import app.tacet.chat.provider.openrouter.OpenRouterClient
import app.tacet.chat.settings.AppLock
import app.tacet.chat.settings.Brightness
import app.tacet.chat.settings.SettingsStore
import app.tacet.chat.spending.KeyWatch
import app.tacet.chat.spending.UsageLog
import app.tacet.chat.ui.Printout
import app.tacet.chat.update.Releases
import app.tacet.chat.update.UpdateCheck
import app.tacet.chat.update.Version
import app.tacet.chat.vault.HistoryKey
import app.tacet.chat.vault.KeyPlace
import app.tacet.chat.vault.KeySetup
import app.tacet.chat.vault.KeySlots
import app.tacet.chat.vault.KeyVault
import app.tacet.chat.vault.MasterKey
import app.tacet.chat.vault.Sealer
import app.tacet.chat.vault.UnlockedPhone
import java.io.File
import kotlin.time.Duration.Companion.days
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Headers.Companion.headersOf

class TacetApp : Application() {
    val parts by lazy { AppParts(this) }

    lateinit var background: BackgroundReplies
        private set

    override fun onCreate() {
        super.onCreate()
        background = BackgroundReplies(this, parts.chat, parts.settings.settings, parts.scope)
    }
}

/** Creates the parts of the app once and decides which part may see which. */
class AppParts(context: Context) {

    /** Lives as long as the app, so work in here goes on when a screen closes. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val sealedKeys = PreferenceDataStoreFactory.create(
        // A damaged file counts as empty. Without this, the app would crash on every start.
        corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
        // This folder is never backed up, on top of backups being off in the manifest.
        produceFile = { File(context.noBackupFilesDir, "keys.preferences_pb") },
    )
    private val sealer = Sealer { MasterKey.get() }
    private val phone = UnlockedPhone(isLocked = context.getSystemService(KeyguardManager::class.java)::isDeviceLocked)
    private val hasSecurityChip = context.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)
    private val vault = KeyVault(sealedKeys, sealer, phone) {
        MasterKey.place()?.let { if (it == KeyPlace.SECURE_PROCESSOR && hasSecurityChip) KeyPlace.PROCESSOR_NOT_CHIP else it }
    }

    private val openRouter = OpenRouterClient(
        http = KeyedHttp.forProvider(ProviderId.OPENROUTER, "api/v1"),
        key = vault.readerFor(ProviderId.OPENROUTER),
    )

    private val publicModels = PublicModels(KeyedHttp.forProvider(ProviderId.OPENROUTER, "api/v1"))

    private val anthropic = DirectClient(
        api = AnthropicApi,
        http = KeyedHttp.forProvider(
            ProviderId.ANTHROPIC, "v1", headersOf("anthropic-version", AnthropicApi.VERSION), MAX_SILENCE_SECONDS,
        ),
        key = vault.readerFor(ProviderId.ANTHROPIC),
        publicModels = publicModels,
    )

    private val openAi = DirectClient(
        api = OpenAiApi,
        http = KeyedHttp.forProvider(ProviderId.OPENAI, "v1", maxSilenceSeconds = MAX_SILENCE_SECONDS),
        key = vault.readerFor(ProviderId.OPENAI),
        publicModels = publicModels,
    )

    private val tinfoilServer = TinfoilServer()

    private val tinfoil = DirectClient(
        api = TinfoilApi(),
        connect = tinfoilServer::connect,
        key = vault.readerFor(ProviderId.TINFOIL),
        publicModels = null,
        problemOf = TinfoilServer::problemOf,
    )

    private val clients: Map<ProviderId, LlmProvider> = mapOf(
        ProviderId.OPENROUTER to openRouter,
        ProviderId.TINFOIL to tinfoil,
        ProviderId.ANTHROPIC to anthropic,
        ProviderId.OPENAI to openAi,
    )

    /** Screens get the vault without the part that reads keys. */
    val keys: KeySlots = vault

    val keySetup = KeySetup(keys, clients) {
        context.getSystemService(ClipboardManager::class.java).clearPrimaryClip()
    }

    private val database = ChatDatabase(File(context.noBackupFilesDir, "history.db"), HistoryKey(sealedKeys, sealer, phone))

    val usageLog: UsageLog = database

    val keyWatch = KeyWatch(database, account = openRouter, keyEnding = { endingOfKey(ProviderId.OPENROUTER) })

    val backups = Backups(context.contentResolver, context.noBackupFilesDir, database, scope)

    val prompts: PromptStore = database

    val pictures = PictureReader(context.contentResolver)

    val documents = DocumentReader(context.contentResolver)

    val incoming = Incoming()

    /** Waits here while the user chooses where to save it. */
    var toPrint: Printout? = null

    val chat = ChatEngine(
        providers = Providers(
            clients = clients,
            keyEndings = ::endingOfKey,
            // Until the settings are loaded, nothing counts as allowed.
            isAllowed = { settings.settings.value?.allows(it) == true },
        ),
        store = database,
        scope = scope,
        defaults = DEFAULTS,
    )

    val settings = SettingsStore(
        PreferenceDataStoreFactory.create(
            corruptionHandler = ReplaceFileCorruptionHandler { SettingsStore.UNREADABLE },
            produceFile = { File(context.noBackupFilesDir, "settings.preferences_pb") },
        ),
        scope,
    )

    /** As Android knows it, so it is always the version that is really installed. */
    val versionName: String = context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()

    val updates = UpdateCheck(Version.of(versionName), Releases()::newest, settings::change)

    val lock = AppLock(
        settings = { settings.settings.value },
        hasScreenLock = context.getSystemService(KeyguardManager::class.java)::isDeviceSecure,
        clock = SystemClock::elapsedRealtime,
    )

    init {
        scope.launch { vault.deleteRetired() }
        scope.launch {
            // The first value belongs to the start of the app, when the screen loads the models anyway.
            settings.settings.filterNotNull().map { it.allows30Days }.distinctUntilChanged().drop(1)
                .collect { chat.loadModels() }
        }
        // Covers the start of the app and every change of the setting.
        scope.launch {
            settings.settings.map { it?.deleteAfterDays }.distinctUntilChanged().collect { deleteOldChats() }
        }
        scope.launch {
            // Android remembers this too, so even the first moment of the next start has the right brightness.
            val modes = context.getSystemService(UiModeManager::class.java)
            settings.settings.filterNotNull().map { it.brightness }.distinctUntilChanged().collect {
                modes.setApplicationNightMode(
                    when (it) {
                        Brightness.SYSTEM -> UiModeManager.MODE_NIGHT_AUTO
                        Brightness.LIGHT -> UiModeManager.MODE_NIGHT_NO
                        Brightness.DARK -> UiModeManager.MODE_NIGHT_YES
                    },
                )
            }
        }
    }

    private suspend fun endingOfKey(provider: ProviderId): String? = keys.stored(provider).first()?.lastFour

    /** Deletes the chats that are older than the user wants to keep them. By default, there is no limit. */
    fun deleteOldChats() {
        val days = settings.settings.value?.deleteAfterDays ?: return
        scope.launch { chat.deleteOlderThan(System.currentTimeMillis() - days.days.inWholeMilliseconds) }
    }

    /** Deletes the chats, the API keys and the master key. The settings stay, except for what they say about a key. */
    fun eraseEverything() {
        scope.launch {
            chat.eraseHistory {
                ProviderId.entries.forEach { vault.delete(it) }
                settings.change { it.copy(knownUse = null) }
                withContext(Dispatchers.IO) { MasterKey.delete() }
            }
        }
    }

    /** Runs whenever the app is opened. The check itself knows when a day is over. */
    fun checkForUpdates() {
        scope.launch { updates.checkIfDue(settings.settings.filterNotNull().first()) }
    }

    private companion object {
        /** For the first chat with a provider. Later ones start with the model that was used last. */
        val DEFAULTS = listOf(
            ModelChoice(ProviderId.OPENROUTER, "openai/gpt-oss-120b"),
            ModelChoice(ProviderId.TINFOIL, "gpt-oss-120b"),
            ModelChoice(ProviderId.ANTHROPIC, "claude-opus-5-6"),
            ModelChoice(ProviderId.OPENAI, "gpt-6.2-sol"),
        ).associateBy { it.provider }

        /** Without a summary of its thinking, a model can be silent for minutes. Both companies wait this long too. */
        const val MAX_SILENCE_SECONDS = 600L
    }
}
