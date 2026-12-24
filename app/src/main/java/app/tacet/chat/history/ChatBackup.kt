package app.tacet.chat.history

import java.io.File
import java.io.IOException

/**
 * Copies all chats to one encrypted file and back.
 *
 * The file is a normal SQLCipher 4 database with a passphrase, so other programs can open it too. It never contains
 * an API key, because those are not in the database.
 */
interface ChatBackup {
    /** Writes to [target], which must not exist yet. */
    suspend fun exportTo(target: File, passphrase: String)

    /**
     * Adds the chats in [source] to those on the phone. Nothing on the phone is changed or deleted. Throws a
     * [BackupException] when the file cannot be used.
     */
    suspend fun importFrom(source: File, passphrase: String): Imported
}

/** [skipped] counts the chats that were already on the phone. */
data class Imported(val added: Int, val skipped: Int)

class BackupException(val reason: Reason) : IOException(reason.name) {
    enum class Reason {
        /** The passphrase is wrong, or the file is something else. Nobody can tell the two apart. */
        UNREADABLE,
        NEWER_APP,
    }
}

/** Short passphrases can be guessed by trying, because an attacker who has the file can try as often as they like. */
const val MIN_PASSPHRASE = 12
