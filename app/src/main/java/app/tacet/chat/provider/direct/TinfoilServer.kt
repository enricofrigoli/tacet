package app.tacet.chat.provider.direct

import app.tacet.chat.provider.KeyedHttp
import app.tacet.chat.provider.Problem
import app.tacet.chat.provider.Problem.Kind
import app.tacet.chat.provider.ProviderId
import java.io.IOException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import sh.tinfoil.AttestationException
import sh.tinfoil.ConfigurationException
import sh.tinfoil.EnclaveHttpClient
import sh.tinfoil.Trust

/**
 * The only way to Tinfoil's server.
 *
 * Tinfoil's library asks the server for a proof that the processor has signed. It compares the code named in
 * there with the code that Tinfoil has published, and then sends only over connections that end inside the
 * server it has checked. If anything is wrong, it sends nothing. It repeats the check by itself when the
 * proof gets old.
 */
internal class TinfoilServer(
    /** Whose published code counts. Tinfoil owns this name on GitHub and in its own registry. */
    private val trust: Trust = Trust.EitherPin(repo = ROUTER, project = ROUTER),
) {
    private val checking = Mutex()
    private var checked: KeyedHttp? = null

    /** Checks the server before the first use. A failed check is not remembered, so the next request tries again. */
    suspend fun connect(): KeyedHttp = checking.withLock {
        checked ?: KeyedHttp.forProvider(
            ProviderId.TINFOIL, "v1", TinfoilApi.HEADERS,
            checkedCalls = EnclaveHttpClient.create(ProviderId.TINFOIL.host, trust),
        ).also { checked = it }
    }

    companion object {
        private const val ROUTER = "tinfoilsh/confidential-model-router"

        /** Null for ordinary trouble with the network. */
        fun problemOf(error: IOException): Problem? = when (error) {
            is AttestationException -> Problem(Kind.NOT_VERIFIED, error.detail)
            is ConfigurationException -> Problem(Kind.UNEXPECTED, error.detail)
            else -> null
        }
    }
}
