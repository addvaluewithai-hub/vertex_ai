package app.assara.work

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import androidx.core.content.ContextCompat

/** What the phone has to allow. Only [files] is required, the others keep it reliable. */
object Access {
    fun files(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else has(context, Manifest.permission.WRITE_EXTERNAL_STORAGE)

    fun notifications(context: Context): Boolean =
        Build.VERSION.SDK_INT < 33 || has(context, Manifest.permission.POST_NOTIFICATIONS)

    fun battery(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

    /** Android puts apps to sleep when nobody opens them for a few months, and nobody has to open this one. */
    fun staysAwakeUnopened(context: Context): Boolean =
        Build.VERSION.SDK_INT < 30 || context.packageManager.isAutoRevokeWhitelisted

    private fun has(context: Context, permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}
