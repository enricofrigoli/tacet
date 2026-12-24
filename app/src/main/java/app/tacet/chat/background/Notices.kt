package app.tacet.chat.background

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import app.tacet.chat.MainActivity
import app.tacet.chat.R

/** The app's notifications. They never contain a title or text from a chat. */
internal class Notices(private val context: Context) {

    private val manager = context.getSystemService(NotificationManager::class.java)

    init {
        val writing = context.getString(R.string.notice_channel_writing)
        val ready = context.getString(R.string.notice_channel_ready)
        manager.createNotificationChannels(
            listOf(
                NotificationChannel(WRITING, writing, NotificationManager.IMPORTANCE_LOW),
                NotificationChannel(READY, ready, NotificationManager.IMPORTANCE_DEFAULT),
            ),
        )
    }

    fun writing(): Notification {
        val stop = Intent(context, ReplyService::class.java).setAction(ReplyService.STOP)
        val onStop = PendingIntent.getService(context, 0, stop, PendingIntent.FLAG_IMMUTABLE)
        return builder(WRITING, R.string.notice_writing, chatId = null)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, context.getString(R.string.chat_stop), onStop).build())
            .build()
    }

    fun announce(chatId: Long, isComplete: Boolean) {
        val text = if (isComplete) R.string.notice_ready else R.string.notice_failed
        manager.notify(READY, READY_ID, builder(READY, text, chatId).setAutoCancel(true).build())
    }

    fun clear() = manager.cancel(READY, READY_ID)

    private fun builder(channel: String, text: Int, chatId: Long?): Notification.Builder {
        val open = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (chatId != null) open.putExtra(MainActivity.CHAT, chatId)
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        return Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_logo)
            .setContentTitle(context.getString(text))
            .setContentIntent(PendingIntent.getActivity(context, text, open, flags))
    }

    companion object {
        const val WRITING_ID = 1
        private const val READY_ID = 2
        private const val WRITING = "writing"
        private const val READY = "ready"
    }
}
