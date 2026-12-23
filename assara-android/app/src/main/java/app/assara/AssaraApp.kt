package app.assara

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import app.assara.data.Db
import app.assara.data.Prefs
import app.assara.media.MediaIndex
import app.assara.media.PhotoSqueezer
import app.assara.media.VideoSqueezer
import app.assara.work.Engine
import java.util.Locale

class AssaraApp : Application() {
    val prefs by lazy { Prefs(this) }
    internal val db by lazy { Db.open(this) }
    val items by lazy { db.items() }
    val index by lazy { MediaIndex(this, items) }
    val engine by lazy { Engine(this, prefs, items, index, VideoSqueezer(this), PhotoSqueezer()) }

    override fun attachBaseContext(base: Context) = super.attachBaseContext(base.inArabic())
}

val Context.app: AssaraApp get() = applicationContext as AssaraApp

/** The app speaks Egyptian Arabic whatever the phone's language is. */
val Egypt: Locale = Locale.forLanguageTag("ar-EG-u-nu-arab")

fun Context.inArabic(): Context = createConfigurationContext(
    Configuration(resources.configuration).apply {
        setLocale(Egypt)
        setLayoutDirection(Egypt)
    },
)
