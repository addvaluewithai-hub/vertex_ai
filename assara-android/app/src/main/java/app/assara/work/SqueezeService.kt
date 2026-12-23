package app.assara.work

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.assara.R
import app.assara.app
import app.assara.data.Settings
import app.assara.inArabic
import app.assara.ui.MainActivity
import app.assara.ui.percent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Stays alive so that a new video is noticed the moment it is saved, with the app closed. */
class SqueezeService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun attachBaseContext(base: Context) = super.attachBaseContext(base.inArabic())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW).apply {
                description = getString(R.string.channel_text)
                setShowBadge(false)
            },
        )
        try {
            ServiceCompat.startForeground(
                this, NOTE_ID, note(Live(), app.prefs.settings.value),
                if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0,
            )
        } catch (e: IllegalStateException) {
            // Restarted by the system at a moment when it does not allow this. WakeJob tries again.
            Log.w("Assara", "Not allowed to run in the background now", e)
            stopSelf()
            return
        }
        app.engine.start()

        scope.launch {
            combine(app.engine.live, app.prefs.settings, ::Pair)
                // Whole percents are enough, the system drops notifications that change too often.
                .map { (live, s) -> Triple(live.shown?.let { it.name to (it.progress * 100).toInt() }, live.hold, s) to live }
                .distinctUntilChanged { a, b -> a.first == b.first }
                .collect { (_, live) ->
                    getSystemService(NotificationManager::class.java)
                        .notify(NOTE_ID, note(live, app.prefs.settings.value))
                }
        }
        scope.launch {
            app.prefs.settings.collect { if (!wanted(it)) stopSelf() }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_PAUSE_OLD) app.prefs.update { it.copy(squeezeOld = false) }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        app.engine.stop()
        super.onDestroy()
    }

    private fun note(live: Live, s: Settings): Notification {
        val active = live.shown
        val title = when {
            active != null -> getString(R.string.note_working, percent(active.progress))
            live.hold != null -> getString(holdText(live.hold!!))
            else -> getString(R.string.note_watching)
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_note)
            .setColor(0xFF1F6B45.toInt())
            .setContentTitle(title)
            .setContentText(active?.name)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .apply {
                if (active != null) setProgress(100, (active.progress * 100).toInt(), active.progress == 0f)
                if (s.squeezeOld && active?.fresh == false) {
                    val pause = PendingIntent.getService(
                        this@SqueezeService, 1,
                        Intent(this@SqueezeService, SqueezeService::class.java).setAction(ACTION_PAUSE_OLD),
                        PendingIntent.FLAG_IMMUTABLE,
                    )
                    addAction(0, getString(R.string.old_pause), pause)
                }
            }
            .build()
    }

    companion object {
        private const val CHANNEL = "work"
        private const val NOTE_ID = 1
        private const val ACTION_PAUSE_OLD = "app.assara.PAUSE_OLD"

        fun wanted(s: Settings) = s.setupAt > 0 && (s.squeezeNew || s.squeezeOld)

        /** Safe to call from anywhere, as often as needed. */
        fun start(context: Context) {
            if (!wanted(context.app.prefs.settings.value) || !Access.files(context)) return
            try {
                ContextCompat.startForegroundService(context, Intent(context, SqueezeService::class.java))
            } catch (e: IllegalStateException) {
                // Android refuses background starts unless battery use is unrestricted. WakeJob tries again.
                Log.w("Assara", "Could not start in the background", e)
            }
        }

        fun holdText(hold: Hold): Int = when (hold) {
            Hold.PERMISSION -> R.string.hold_permission
            Hold.CAMERA -> R.string.hold_camera
            Hold.BATTERY -> R.string.hold_battery
            Hold.CHARGER -> R.string.hold_charger
            Hold.HEAT -> R.string.hold_heat
        }
    }
}
