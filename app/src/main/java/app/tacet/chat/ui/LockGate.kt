package app.tacet.chat.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.withResumed
import app.tacet.chat.R
import app.tacet.chat.settings.AppLock
import app.tacet.chat.settings.Settings
import kotlinx.coroutines.launch

/** Shows [content] only when the app is not locked. Behind a closed lock, it does not exist at all. */
@Composable
fun LockGate(settings: Settings?, lock: AppLock, confirm: suspend (String) -> Boolean, content: @Composable () -> Unit) {
    when {
        settings == null -> Backdrop {}
        lock.isClosed(settings) -> LockScreen(confirm, onOpen = lock::open)
        else -> content()
    }
}

@Composable
private fun LockScreen(confirm: suspend (String) -> Boolean, onOpen: () -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    val title = stringResource(R.string.lock_open_title)
    suspend fun ask() {
        if (confirm(title)) onOpen()
    }
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            // Android refuses to ask while the app is still behind the phone's own lock screen.
            lifecycle.withResumed { }
            ask()
        }
    }
    Backdrop {
        Column(
            Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(32.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Hero(R.drawable.ic_lock, stringResource(R.string.lock_closed), Accent.PRIMARY)
            BigButton(stringResource(R.string.lock_open), { scope.launch { ask() } }, Modifier.widthIn(min = 200.dp))
        }
    }
}
