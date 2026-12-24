package app.tacet.chat.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import app.tacet.chat.provider.Privacy
import app.tacet.chat.provider.ProviderId
import app.tacet.chat.spending.KnownUse
import app.tacet.chat.update.Release
import app.tacet.chat.update.Releases
import app.tacet.chat.update.Version
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class Settings(
    /** Asks for a fingerprint or the phone's PIN before the app shows anything. */
    val isLockOn: Boolean = false,
    /** How long the user can leave the app before it locks. */
    val lockAfterMinutes: Int = 1,
    val blocksScreenshots: Boolean = false,
    /** Whether a notification says that a reply is ready. */
    val announcesReplies: Boolean = false,
    /** Chats without a new message for this long are deleted. Null keeps them until the user deletes them. */
    val deleteAfterDays: Int? = null,
    /** Whether providers that keep prompts for about 30 days can be used. */
    val allows30Days: Boolean = true,
    val brightness: Brightness = Brightness.SYSTEM,
    /** Whether the colours come from the phone's wallpaper instead of the app. */
    val usesWallpaperColors: Boolean = false,
    /** Spending of the OpenRouter key that did not come from this app but that the user recognised. */
    val knownUse: KnownUse? = null,
    /** Whether the app asks GitHub for a new version once a day. */
    val checksForUpdates: Boolean = true,
    /** When GitHub answered for the last time, or 0. */
    val lastUpdateCheck: Long = 0,
    /** The newest version at that time. */
    val foundRelease: Release? = null,
    /** The version that the user does not want to hear about again. */
    val postponed: Version? = null,
) {
    fun allows(provider: ProviderId) = provider.privacy != Privacy.KEPT_30_DAYS || allows30Days
}

enum class Brightness { SYSTEM, LIGHT, DARK }

/** Keeps the settings on the phone. */
class SettingsStore(private val store: DataStore<Preferences>, private val scope: CoroutineScope) {

    /** Null until the settings are loaded. Nothing may be shown before that, because the lock may be on. */
    val settings: StateFlow<Settings?> = store.data
        .catch { if (it is IOException) emit(UNREADABLE) else throw it }
        .map { read(it) }
        .stateIn(scope, SharingStarted.Eagerly, null)

    fun change(edit: (Settings) -> Settings) {
        scope.launch {
            try {
                store.edit { write(edit(read(it)), it) }
            } catch (_: IOException) {
                // The switch on the screen stays where it was, so the user can see that nothing changed.
            }
        }
    }

    private fun read(saved: Preferences): Settings {
        val default = Settings()
        return Settings(
            isLockOn = saved[LOCK] ?: default.isLockOn,
            lockAfterMinutes = saved[LOCK_AFTER] ?: default.lockAfterMinutes,
            blocksScreenshots = saved[BLOCK_SCREENSHOTS] ?: default.blocksScreenshots,
            announcesReplies = saved[ANNOUNCE] ?: default.announcesReplies,
            deleteAfterDays = saved[DELETE_AFTER],
            allows30Days = saved[ALLOW_30_DAYS] ?: default.allows30Days,
            brightness = Brightness.entries.find { it.name == saved[BRIGHTNESS] } ?: default.brightness,
            usesWallpaperColors = saved[WALLPAPER] ?: default.usesWallpaperColors,
            knownUse = saved[KNOWN_USE]?.let(::readKnownUse),
            checksForUpdates = saved[CHECK_UPDATES] ?: default.checksForUpdates,
            lastUpdateCheck = saved[LAST_UPDATE_CHECK] ?: default.lastUpdateCheck,
            foundRelease = saved[FOUND_RELEASE]?.let(::readRelease),
            postponed = saved[POSTPONED]?.let(Version::of),
        )
    }

    private fun write(settings: Settings, to: MutablePreferences) {
        to[LOCK] = settings.isLockOn
        to[LOCK_AFTER] = settings.lockAfterMinutes
        to[BLOCK_SCREENSHOTS] = settings.blocksScreenshots
        to[ANNOUNCE] = settings.announcesReplies
        to[ALLOW_30_DAYS] = settings.allows30Days
        to[BRIGHTNESS] = settings.brightness.name
        to[WALLPAPER] = settings.usesWallpaperColors
        val known = settings.knownUse
        if (known == null) to.remove(KNOWN_USE) else to[KNOWN_USE] = "${known.month} ${known.keyEnding} ${known.amount}"
        to[CHECK_UPDATES] = settings.checksForUpdates
        to[LAST_UPDATE_CHECK] = settings.lastUpdateCheck
        val release = settings.foundRelease
        if (release == null) to.remove(FOUND_RELEASE) else to[FOUND_RELEASE] = "${release.version} ${release.download}"
        if (settings.postponed == null) to.remove(POSTPONED) else to[POSTPONED] = settings.postponed.toString()
        if (settings.deleteAfterDays == null) to.remove(DELETE_AFTER) else to[DELETE_AFTER] = settings.deleteAfterDays
    }

    private fun readRelease(saved: String): Release? {
        val version = Version.of(saved.substringBefore(' ')) ?: return null
        return Release(version, saved.substringAfter(' ')).takeIf { Releases.isOurs(it.download) }
    }

    private fun readKnownUse(saved: String): KnownUse? {
        val (month, ending, amount) = saved.split(' ').takeIf { it.size == 3 } ?: return null
        return KnownUse(month, ending, amount.toDoubleOrNull() ?: return null)
    }

    companion object {
        private val LOCK = booleanPreferencesKey("lock")
        private val LOCK_AFTER = intPreferencesKey("lock_after_minutes")
        private val BLOCK_SCREENSHOTS = booleanPreferencesKey("block_screenshots")
        private val ANNOUNCE = booleanPreferencesKey("announce_replies")
        private val DELETE_AFTER = intPreferencesKey("delete_after_days")
        private val ALLOW_30_DAYS = booleanPreferencesKey("allow_30_days")
        private val BRIGHTNESS = stringPreferencesKey("brightness")
        private val WALLPAPER = booleanPreferencesKey("wallpaper_colors")
        private val KNOWN_USE = stringPreferencesKey("known_use")
        private val CHECK_UPDATES = booleanPreferencesKey("check_updates")
        private val LAST_UPDATE_CHECK = longPreferencesKey("last_update_check")
        private val FOUND_RELEASE = stringPreferencesKey("found_release")
        private val POSTPONED = stringPreferencesKey("postponed_version")

        /** Stands in for damaged settings. It is the strict choice, so that damage cannot open, allow or contact anything. */
        val UNREADABLE = preferencesOf(LOCK to true, ALLOW_30_DAYS to false, CHECK_UPDATES to false)
    }
}
