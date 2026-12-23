package app.assara.work

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import app.assara.R
import app.assara.app
import app.assara.data.Item
import app.assara.data.Kept
import app.assara.data.Kind
import app.assara.ui.MainActivity
import app.assara.ui.daysText
import app.assara.ui.size
import app.assara.ui.thumbnail
import java.io.File

/** One quiet notification per new video, with a button that keeps it in full quality. */
class KeepNotes(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    /** @param source where the file is right now, for its picture */
    fun waiting(item: Item, source: File) = show(
        item.path, source,
        context.getString(R.string.note_new_title, context.size(source.length())),
        context.getString(if (item.hiddenPath != null) R.string.note_new_hidden else R.string.note_new_text),
        R.string.note_new_keep, lastsMs = 24 * 60 * 60_000L,
    )

    fun kept(kept: Kept, days: Int) = show(
        kept.originalPath, File(kept.path),
        context.getString(R.string.note_kept_title, context.size(kept.originalBytes), context.size(kept.smallBytes)),
        context.getString(R.string.note_kept_text, context.daysText(days)),
        R.string.note_kept_restore, lastsMs = kept.until - kept.savedAt,
    )

    fun cancel(originalPath: String) = manager.cancel(originalPath, ID)

    private fun show(originalPath: String, source: File, title: String, text: String, button: Int, lastsMs: Long) {
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.channel_keep), NotificationManager.IMPORTANCE_LOW).apply {
                description = context.getString(R.string.channel_keep_text)
                setShowBadge(false)
            },
        )
        val keep = PendingIntent.getBroadcast(
            context, 0,
            Intent(context, KeepReceiver::class.java).setData(Uri.fromParts(SCHEME, originalPath, null)),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val note: Notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_note)
            .setColor(0xFF1F6B45.toInt())
            .setLargeIcon(runCatching { thumbnail(source, Kind.VIDEO) }.getOrNull())
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setTimeoutAfter(lastsMs)
            .addAction(0, context.getString(button), keep)
            .build()
        manager.notify(originalPath, ID, note)
    }

    companion object {
        private const val CHANNEL = "keep"
        private const val ID = 2
        const val SCHEME = "assara"
    }
}

class KeepReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val path = intent.data?.schemeSpecificPart ?: return
        val pending = goAsync()
        context.app.engine.keepOriginal(path).invokeOnCompletion { pending.finish() }
    }
}
