package app.assara

import android.graphics.Bitmap
import android.os.Looper
import android.os.PowerManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import app.assara.data.Item
import app.assara.data.Kept
import app.assara.data.Kind
import app.assara.data.Settings
import app.assara.data.State
import app.assara.data.Totals
import app.assara.ui.Hero
import app.assara.ui.Home
import app.assara.ui.KeptPage
import app.assara.ui.Look
import app.assara.ui.SettingsPage
import app.assara.ui.Setup
import app.assara.work.Active
import app.assara.work.Hold
import app.assara.work.Live
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowEnvironment
import java.io.File

/** Draws every screen without a phone. The pictures land in build/screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "ar-rEG-ldrtl-w392dp-h850dp-420dpi")
class ScreensTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val app get() = RuntimeEnvironment.getApplication() as AssaraApp

    // Room's threads are shared by all tests, and a database left open keeps one of them.
    @After fun closeDatabase() = app.db.close()

    private fun draw(name: String, content: @Composable () -> Unit) {
        compose.mainClock.autoAdvance = false
        compose.setContent { Look(content) }
        compose.mainClock.advanceTimeBy(900)
        shoot(name)
    }

    private fun shoot(name: String) {
        val file = File("build/screens/$name.png").apply { parentFile!!.mkdirs() }
        file.outputStream().use {
            compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    /** The database answers on its own thread, in its own time. */
    private fun waitFor(text: Int) {
        val shown = hasText(app.getString(text))
        for (i in 1..200) {
            compose.mainClock.advanceTimeBy(100)
            if (compose.onAllNodes(shown).fetchSemanticsNodes().isNotEmpty()) return
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(50)
        }
    }

    private fun fill() = runBlocking {
        fun item(name: String, kind: Kind, before: Long, after: Long, state: State = State.DONE, reason: String? = null, fresh: Boolean = true) = Item(
            path = "/storage/emulated/0/DCIM/Camera/$name", kind = kind, folder = "/storage/emulated/0/DCIM/Camera",
            bytes = after, originalBytes = before, estimatedBytes = after, modifiedMs = 1, fresh = fresh,
            state = state, reason = reason, finishedAt = if (state == State.WAITING) 0 else before,
        )
        app.items.put(
            listOf(
                item("VID_20260718_142530.mp4", Kind.VIDEO, 3_412_000_000, 251_000_000),
                item("IMG_20260718_141102.jpg", Kind.PHOTO, 4_800_000, 870_000),
                item("VID_20260717_201144.mp4", Kind.VIDEO, 96_000_000, 96_000_000, State.SKIPPED, "SLOW_MOTION"),
                item("VID_20260715_091833.mp4", Kind.VIDEO, 212_000_000, 18_400_000),
                item("VID_OLD_1.mp4", Kind.VIDEO, 21_000_000_000, 1_900_000_000, State.WAITING, fresh = false),
            ) + (1..1_239).map { item("OLD_$it.jpg", Kind.PHOTO, 4_100_000, 900_000, State.WAITING, fresh = false) },
        )
    }

    @Test fun setup() {
        ShadowEnvironment.addExternalDir("primary")
        draw("setup") { Setup(0) {} }
    }

    @Test fun homeEmpty() = draw("home-empty") { Home(0) {} }

    @Test fun home() {
        fill()
        draw("home") { Home(0) {} }
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(6)
        compose.mainClock.advanceTimeBy(600)
        shoot("home-recent")
    }

    @Test fun `a phone that would put the app to sleep shows how to stop that`() {
        shadowOf(app.getSystemService(PowerManager::class.java)).setIgnoringBatteryOptimizations(app.packageName, true)
        draw("home-unused") { Home(0) {} }
        compose.onNodeWithText(app.getString(R.string.unused_title)).assertExists()
        compose.onNodeWithText(app.getString(R.string.battery_title)).assertDoesNotExist()
    }

    @Test fun `the old library only starts after a clear yes`() {
        fill()
        draw("home-before-ask") { Home(0) {} }
        waitFor(R.string.old_start)
        compose.onNodeWithText(app.getString(R.string.old_start)).performClick()
        compose.mainClock.advanceTimeBy(500)
        shoot("ask")
        assertFalse(app.prefs.settings.value.squeezeOld)
        compose.onNodeWithText(app.getString(R.string.old_ask)).assertExists()
    }

    @Test fun working() = draw("hero-states") {
        val some = Totals(128, 3_900_000_000, 420_000_000)
        Column {
            Hero(some, Live(mapOf(Kind.VIDEO to Active("VID_20260718_142530.mp4", Kind.VIDEO, true, 212_000_000, .43f))), Settings(1), some) {}
            Hero(some, Live(holds = mapOf(Kind.VIDEO to Hold.BATTERY)), Settings(1), some) {}
        }
    }

    private fun fillKept() = runBlocking {
        val day = 24 * 60 * 60_000L
        fun kept(name: String, kind: Kind, before: Long, after: Long, left: Int) = Kept(
            path = "/storage/emulated/0/DCIM/Camera/.assara-keep-$name", originalPath = "/storage/emulated/0/DCIM/Camera/$name",
            originalBytes = before, smallPath = "/storage/emulated/0/DCIM/Camera/$name", smallBytes = after,
            kind = kind, savedAt = left.toLong(), until = 1_798_000_000_000 + left * day,
        )
        app.items.put(kept("VID_20260718_142530.mp4", Kind.VIDEO, 3_412_000_000, 251_000_000, 3))
        app.items.put(kept("VID_20260715_091833.mp4", Kind.VIDEO, 212_000_000, 18_400_000, 2))
        app.items.put(kept("IMG_20260718_141102.jpg", Kind.PHOTO, 4_800_000, 870_000, 3))
    }

    @Test fun `home tells how much the originals still take`() {
        fill()
        fillKept()
        draw("home-kept") { Home(0) {} }
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(3)
        compose.mainClock.advanceTimeBy(600)
        shoot("home-kept")
        compose.onNodeWithText(app.getString(R.string.kept_open)).assertExists()
    }

    @Test fun `originals are only cleared after a clear yes`() {
        fillKept()
        draw("kept") { KeptPage {} }
        waitFor(R.string.kept_drop)
        shoot("kept")
        compose.onNodeWithText(app.getString(R.string.kept_drop)).performClick()
        compose.mainClock.advanceTimeBy(500)
        shoot("kept-ask")
        assertEquals(3, runBlocking { app.items.keptPaths() }.size)
        compose.onNodeWithText(app.getString(R.string.kept_ask)).assertExists()
    }

    @Config(qualifiers = "+night")
    @Test fun homeDark() {
        fill()
        draw("home-dark") { Home(0) {} }
    }

    @Test fun settings() = draw("settings") { SettingsPage {} }
}
