package app.assara.data

import android.content.Context
import androidx.core.content.edit
import app.assara.core.Quality
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class Settings(
    /** When the user finished setup; 0 before that. Files added later count as new. */
    val setupAt: Long = 0,
    val squeezeNew: Boolean = true,
    val squeezeOld: Boolean = false,
    val videos: Boolean = true,
    val photos: Boolean = true,
    val quality: Quality = Quality.MEDIUM,
    val oldOnlyCharging: Boolean = false,
    /** Hide a new video from other apps until its small copy is ready. */
    val hideUntilDone: Boolean = true,
    /** Days the original stays on the phone, out of sight, after its small copy is ready. */
    val keepDays: Int = 3,
    /** The card about turning on Google Photos has done its job. */
    val photosOpened: Boolean = false,
    val motionPhotos: Boolean = false,
    /** Folders the user switched on or off by hand. Everything else follows the default. */
    val foldersOn: Set<String> = emptySet(),
    val foldersOff: Set<String> = emptySet(),
) {
    fun includes(folder: String): Boolean = when (folder) {
        in foldersOff -> false
        in foldersOn -> true
        else -> isCameraFolder(folder)
    }

    companion object {
        fun isCameraFolder(folder: String) = "/DCIM/" in "$folder/"
    }
}

class Prefs(context: Context) {
    private val store = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(load())
    val settings: StateFlow<Settings> = state.asStateFlow()

    @Synchronized
    fun update(change: (Settings) -> Settings) {
        val next = change(state.value)
        store.edit {
            putLong("setupAt", next.setupAt)
            putBoolean("squeezeNew", next.squeezeNew)
            putBoolean("squeezeOld", next.squeezeOld)
            putBoolean("videos", next.videos)
            putBoolean("photos", next.photos)
            putString("quality", next.quality.name)
            putBoolean("oldOnlyCharging", next.oldOnlyCharging)
            putBoolean("hideUntilDone", next.hideUntilDone)
            putInt("keepDays", next.keepDays)
            putBoolean("photosOpened", next.photosOpened)
            putBoolean("motionPhotos", next.motionPhotos)
            putStringSet("foldersOn", next.foldersOn)
            putStringSet("foldersOff", next.foldersOff)
        }
        state.value = next
    }

    private fun load(): Settings {
        val d = Settings()
        return Settings(
            setupAt = store.getLong("setupAt", d.setupAt),
            squeezeNew = store.getBoolean("squeezeNew", d.squeezeNew),
            squeezeOld = store.getBoolean("squeezeOld", d.squeezeOld),
            videos = store.getBoolean("videos", d.videos),
            photos = store.getBoolean("photos", d.photos),
            quality = Quality.entries.find { it.name == store.getString("quality", null) } ?: d.quality,
            oldOnlyCharging = store.getBoolean("oldOnlyCharging", d.oldOnlyCharging),
            hideUntilDone = store.getBoolean("hideUntilDone", d.hideUntilDone),
            keepDays = store.getInt("keepDays", d.keepDays),
            photosOpened = store.getBoolean("photosOpened", d.photosOpened),
            motionPhotos = store.getBoolean("motionPhotos", d.motionPhotos),
            foldersOn = store.getStringSet("foldersOn", null).orEmpty().toSet(),
            foldersOff = store.getStringSet("foldersOff", null).orEmpty().toSet(),
        )
    }
}
