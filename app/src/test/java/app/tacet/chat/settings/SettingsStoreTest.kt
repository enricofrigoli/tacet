package app.tacet.chat.settings

import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import app.tacet.chat.provider.ProviderId
import app.tacet.chat.spending.KnownUse
import app.tacet.chat.update.Release
import app.tacet.chat.update.Version
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SettingsStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    /** Opens the file like a new start of the app, and closes it again afterwards. */
    private fun <T> start(file: File, work: suspend (SettingsStore) -> T): T = runBlocking {
        val job = Job()
        val scope = CoroutineScope(Dispatchers.IO + job)
        val store = PreferenceDataStoreFactory.create(
            corruptionHandler = ReplaceFileCorruptionHandler { SettingsStore.UNREADABLE },
            scope = scope,
        ) { file }
        try {
            withTimeout(10_000) { work(SettingsStore(store, scope)) }
        } finally {
            job.cancelAndJoin()
        }
    }

    private suspend fun SettingsStore.loaded() = settings.filterNotNull().first()

    @Test
    fun `the lock, blocked screenshots, notifications and auto-delete are off until the user turns them on`() {
        val first = start(File(folder.root, "new.preferences_pb")) { it.loaded() }
        val off = Settings(
            isLockOn = false, lockAfterMinutes = 1, blocksScreenshots = false, announcesReplies = false, deleteAfterDays = null,
            allows30Days = true, brightness = Brightness.SYSTEM, usesWallpaperColors = false,
        )
        assertEquals(off, first)
    }

    @Test
    fun `keeps every setting after a restart`() {
        val file = File(folder.root, "kept.preferences_pb")
        val all = Settings(
            isLockOn = true, lockAfterMinutes = 5, blocksScreenshots = true, announcesReplies = true, deleteAfterDays = 30,
            allows30Days = false, brightness = Brightness.DARK, usesWallpaperColors = true,
            knownUse = KnownUse("2026-12", "1a2b", 0.42),
            checksForUpdates = false, lastUpdateCheck = 1_798_000_000_000,
            foundRelease = Release(Version.of("0.10")!!, "https://github.com/someone/tacet/releases/download/v0.10/tacet-0.10.apk"),
            postponed = Version.of("0.10"),
        )
        for (wanted in listOf(all, all.copy(deleteAfterDays = null, knownUse = null, foundRelease = null, postponed = null))) {
            start(file) { store ->
                store.change { wanted }
                store.settings.first { it == wanted }
            }
            assertEquals(wanted, start(file) { it.loaded() })
        }
    }

    @Test
    fun `a damaged file opens no locked app, allows no provider that keeps chats and deletes nothing`() {
        val file = File(folder.root, "damaged.preferences_pb").apply { writeText("not settings at all") }
        val settings = start(file) { it.loaded() }
        assertTrue(settings.isLockOn)
        assertNull(settings.deleteAfterDays)
        assertFalse(settings.checksForUpdates)
        assertEquals(listOf(ProviderId.OPENROUTER, ProviderId.TINFOIL), ProviderId.entries.filter { settings.allows(it) })
    }
}
