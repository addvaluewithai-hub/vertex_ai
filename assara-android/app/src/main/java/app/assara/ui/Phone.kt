package app.assara.ui

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.Settings
import app.assara.data.Kind
import app.assara.media.MediaIndex

/** Doors into other apps and the phone's own settings. Each one falls back when a phone lacks it. */
object Phone {
    private fun Context.tryOpen(vararg intents: Intent): Boolean = intents.any {
        try {
            startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    private fun Context.self() = Uri.fromParts("package", packageName, null)

    private fun Context.details() = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, self())

    fun askForFiles(context: Context) {
        if (Build.VERSION.SDK_INT < 30) return
        context.tryOpen(
            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, context.self()),
            Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
            context.details(),
        )
    }

    fun openDetails(context: Context) {
        context.tryOpen(context.details())
    }

    @SuppressLint("BatteryLife") // Reacting the moment a video is saved is what this app is for.
    fun askForBattery(context: Context) {
        context.tryOpen(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, context.self()),
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            context.details(),
        )
    }

    /** The switch is on the app's own page, except on Android 11 where it has a page to itself. */
    fun openUnusedSwitch(context: Context) {
        val own = if (Build.VERSION.SDK_INT == 30) Intent(Intent.ACTION_AUTO_REVOKE_PERMISSIONS, context.self()) else null
        context.tryOpen(*listOfNotNull(own, context.details()).toTypedArray())
    }

    /** Pages where some makers keep a second, undocumented switch for background work. */
    fun openAutostart(context: Context) {
        val pages = listOf(
            "com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity",
            "com.coloros.safecenter" to "com.coloros.safecenter.permission.startup.StartupAppListActivity",
            "com.coloros.safecenter" to "com.coloros.safecenter.startupapp.StartupAppListActivity",
            "com.oppo.safe" to "com.oppo.safe.permission.startup.StartupAppListActivity",
            "com.vivo.permissionmanager" to "com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
            "com.iqoo.secure" to "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager",
            "com.huawei.systemmanager" to "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
            "com.transsion.phonemanager" to "com.itel.autobootmanager.activity.AutoBootMgrActivity",
        ).map { (pkg, cls) -> Intent().setComponent(ComponentName(pkg, cls)) }
        context.tryOpen(*pages.toTypedArray(), context.details())
    }

    fun openGooglePhotos(context: Context) {
        val app = context.packageManager.getLaunchIntentForPackage("com.google.android.apps.photos")
        val web = Intent(Intent.ACTION_VIEW, Uri.parse("https://photos.google.com"))
        context.tryOpen(*listOfNotNull(app, web).toTypedArray())
    }

    @Suppress("DEPRECATION")
    fun openFile(context: Context, path: String, kind: Kind) {
        val base = MediaIndex.uri(kind)
        val id = context.contentResolver.query(
            base, arrayOf(MediaStore.MediaColumns._ID), "${MediaStore.MediaColumns.DATA} = ?", arrayOf(path), null,
        )?.use { if (it.moveToFirst()) it.getLong(0) else null } ?: return
        context.tryOpen(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(ContentUris.withAppendedId(base, id), if (kind == Kind.VIDEO) "video/*" else "image/*")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
        )
    }
}
