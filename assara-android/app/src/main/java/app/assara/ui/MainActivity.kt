package app.assara.ui

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.assara.app
import app.assara.inArabic
import app.assara.work.Access
import app.assara.work.SqueezeService
import app.assara.work.WakeJob

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(base: Context) = super.attachBaseContext(base.inArabic())

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        setContent {
            Look {
                val context = LocalContext.current
                val settings by app.prefs.settings.collectAsStateWithLifecycle()
                // Permissions change outside the app, so look again each time it comes back.
                var visit by remember { mutableIntStateOf(0) }
                LifecycleResumeEffect(Unit) {
                    visit++
                    onPauseOrDispose { }
                }
                val allowed = remember(visit) { Access.files(context) }
                val ready = allowed && settings.setupAt > 0
                LaunchedEffect(visit, ready) {
                    if (ready) {
                        WakeJob.schedule(context)
                        SqueezeService.start(context)
                        app.engine.refresh()
                    }
                }

                var inSettings by rememberSaveable { mutableStateOf(false) }
                val dark = isSystemInDarkTheme()
                LaunchedEffect(inSettings, dark, ready) {
                    // The settings page is pale at the top, everything else is green.
                    WindowCompat.getInsetsController(window, window.decorView)
                        .isAppearanceLightStatusBars = ready && inSettings && !dark
                }

                when {
                    !ready -> Setup(visit) {
                        app.prefs.update { if (it.setupAt == 0L) it.copy(setupAt = System.currentTimeMillis()) else it }
                    }
                    inSettings -> {
                        BackHandler { inSettings = false }
                        SettingsPage { inSettings = false }
                    }
                    else -> Home(visit) { inSettings = true }
                }
            }
        }
    }
}
