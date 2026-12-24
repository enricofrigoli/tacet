package app.tacet.chat.background

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import app.tacet.chat.TacetApp
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Tells Android that the app still has work to do while replies arrive, so it is not stopped when the user
 * leaves it or locks the phone. The replies themselves run in the chat engine.
 */
class ReplyService : Service() {

    private val scope = MainScope()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as TacetApp
        startForeground(Notices.WRITING_ID, app.background.notices.writing(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        scope.launch {
            if (intent?.action == STOP) app.parts.chat.stopAll()
            app.parts.chat.replying.first { it.isEmpty() }
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    /** Android allows six hours a day in the background. A service that goes on after this crashes the app. */
    override fun onTimeout(startId: Int, fgsType: Int) = stopSelf()

    override fun onDestroy() = scope.cancel()

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val STOP = "stop"
    }
}
