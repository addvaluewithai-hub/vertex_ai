package app.assara.work

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import androidx.core.content.ContextCompat
import app.assara.data.Kind
import app.assara.data.Settings

/** Why work that is waiting is not moving. */
enum class Hold { PERMISSION, CAMERA, BATTERY, CHARGER, HEAT }

/** Watches the phone so that squeezing never gets in the way of using it. */
class Conditions(
    private val context: Context,
    private val onCameraOpened: () -> Unit,
    private val onChange: () -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private val camerasInUse = mutableSetOf<String>()

    @Volatile private var cameraBusy = false

    private val cameras = object : CameraManager.AvailabilityCallback() {
        override fun onCameraUnavailable(id: String) {
            main.removeCallbacks(cameraClosed)
            camerasInUse += id
            if (!cameraBusy) {
                cameraBusy = true
                onCameraOpened()
            }
        }

        override fun onCameraAvailable(id: String) {
            camerasInUse -= id
            // Switching lenses closes and reopens the camera, so wait before calling it closed.
            if (cameraBusy && camerasInUse.isEmpty()) main.postDelayed(cameraClosed, 2_500)
        }
    }
    private val cameraClosed = Runnable {
        cameraBusy = false
        onChange()
    }

    private val power = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = onChange()
    }

    fun start() {
        context.getSystemService(CameraManager::class.java)?.registerAvailabilityCallback(cameras, main)
        ContextCompat.registerReceiver(
            context, power,
            IntentFilter().apply {
                addAction(Intent.ACTION_POWER_CONNECTED)
                addAction(Intent.ACTION_POWER_DISCONNECTED)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    fun stop() {
        context.getSystemService(CameraManager::class.java)?.unregisterAvailabilityCallback(cameras)
        context.unregisterReceiver(power)
        main.removeCallbacks(cameraClosed)
        main.post {
            camerasInUse.clear()
            cameraBusy = false
        }
    }

    fun hold(kind: Kind, fresh: Boolean, settings: Settings): Hold? {
        // The camera and the squeezer share one video chip. A recording must never lose frames to us.
        if (kind == Kind.VIDEO && cameraBusy) return Hold.CAMERA
        if (Build.VERSION.SDK_INT >= 29) {
            val heat = context.getSystemService(PowerManager::class.java).currentThermalStatus
            if (heat >= PowerManager.THERMAL_STATUS_SEVERE) return Hold.HEAT
        }
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
        val plugged = battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        if (plugged) return null
        if (!fresh && settings.oldOnlyCharging) return Hold.CHARGER
        val percent = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, 100) * 100 /
            battery.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        return if (percent < (if (fresh) 10 else 20)) Hold.BATTERY else null
    }
}
