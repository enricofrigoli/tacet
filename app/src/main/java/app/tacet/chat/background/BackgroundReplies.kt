package app.tacet.chat.background

import android.app.Activity
import android.app.Application
import android.app.ForegroundServiceStartNotAllowedException
import android.content.Intent
import android.os.Bundle
import app.tacet.chat.chat.ChatEngine
import app.tacet.chat.chat.ChatMessage.State
import app.tacet.chat.chat.ChatSession
import app.tacet.chat.settings.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Keeps the app alive while replies arrive. If the user wants it, a notification says when one is ready. */
class BackgroundReplies(
    private val app: Application,
    private val engine: ChatEngine,
    private val settings: StateFlow<Settings?>,
    scope: CoroutineScope,
) {

    internal val notices = Notices(app)
    private var visibleScreens = 0

    init {
        app.registerActivityLifecycleCallbacks(Visibility())
        scope.launch {
            var before = emptySet<ChatSession>()
            engine.replying.collect { now ->
                if (before.isEmpty() && now.isNotEmpty()) startService()
                if (visibleScreens == 0) (before - now).forEach { announce(it) }
                before = now
            }
        }
    }

    private fun startService() {
        try {
            app.startForegroundService(Intent(app, ReplyService::class.java))
        } catch (_: ForegroundServiceStartNotAllowedException) {
            // The user left in the same moment. The reply goes on for as long as Android lets the app run.
        }
    }

    private fun announce(chat: ChatSession) {
        if (settings.value?.announcesReplies != true) return
        val state = chat.messages.value.lastOrNull()?.state
        val id = chat.id ?: return
        if (state is State.Done || state is State.Failed) notices.announce(id, isComplete = state is State.Done)
    }

    private inner class Visibility : Application.ActivityLifecycleCallbacks {
        override fun onActivityStarted(activity: Activity) {
            visibleScreens++
            notices.clear()
        }

        override fun onActivityStopped(activity: Activity) {
            visibleScreens--
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }
}
