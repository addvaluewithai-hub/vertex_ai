package app.assara

import app.assara.core.PhotoFacts
import app.assara.core.PhotoPlan
import app.assara.core.Planner
import app.assara.core.Quality
import app.assara.core.Skip
import app.assara.core.VideoFacts
import app.assara.core.VideoPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlannerTest {
    private fun clip(w: Int, h: Int, mbps: Double, seconds: Int = 60, fps: Float = 30f, capture: Float = 0f) =
        VideoFacts((mbps * 1e6 / 8 * seconds).toLong(), w, h, seconds * 1000L, fps, capture)

    @Test fun `a normal phone video shrinks by more than 85 percent`() {
        val source = clip(1920, 1080, 17.0)
        val plan = Planner.video(source, Quality.MEDIUM) as VideoPlan.Encode
        assertEquals(720, plan.shortSide)
        assertNull(plan.dropToFps)
        assertTrue(plan.estimatedBytes < source.bytes * 0.15)
    }

    @Test fun `portrait and landscape get the same plan`() {
        assertEquals(
            Planner.video(clip(3840, 2160, 45.0), Quality.MEDIUM),
            Planner.video(clip(2160, 3840, 45.0), Quality.MEDIUM),
        )
    }

    @Test fun `high frame rates are halved evenly`() {
        assertEquals(30f, (Planner.video(clip(1920, 1080, 25.0, fps = 59.9f), Quality.MEDIUM) as VideoPlan.Encode).dropToFps)
        assertEquals(25f, (Planner.video(clip(1920, 1080, 25.0, fps = 50f), Quality.MEDIUM) as VideoPlan.Encode).dropToFps)
    }

    @Test fun `our own output is never squeezed a second time`() {
        for (q in Quality.entries) for (source in listOf(clip(3840, 2160, 45.0), clip(1920, 1080, 17.0), clip(1280, 720, 12.0))) {
            val plan = Planner.video(source, q) as? VideoPlan.Encode ?: continue
            val short = plan.shortSide ?: minOf(source.width, source.height)
            // Hardware encoders overshoot; allow for a quarter more than was asked.
            val again = VideoFacts(plan.estimatedBytes * 5 / 4, short * 16 / 9, short, source.durationMs, 30f)
            assertEquals("$q $source", VideoPlan.Leave(Skip.LIGHT), Planner.video(again, q))
        }
    }

    @Test fun `chat videos and slow motion are left alone`() {
        assertEquals(VideoPlan.Leave(Skip.LIGHT), Planner.video(clip(848, 480, 1.2), Quality.MEDIUM))
        assertEquals(VideoPlan.Leave(Skip.SLOW_MOTION), Planner.video(clip(1920, 1080, 40.0, capture = 240f), Quality.MEDIUM))
        assertEquals(VideoPlan.Leave(Skip.SLOW_MOTION), Planner.video(clip(1920, 1080, 40.0, fps = 120f), Quality.MEDIUM))
    }

    @Test fun `a 12 MP photo keeps its shape and shrinks`() {
        val plan = Planner.photo(PhotoFacts(4_200_000, 4000, 3000, "image/jpeg"), Quality.MEDIUM) as PhotoPlan.Encode
        assertEquals(4.0 / 3, plan.width.toDouble() / plan.height, 0.01)
        assertTrue(plan.width.toLong() * plan.height <= 5_010_000)
        assertTrue(plan.estimatedBytes < 1_100_000)
    }

    @Test fun `a panorama keeps most of its height`() {
        val plan = Planner.photo(PhotoFacts(14_000_000, 12000, 2500, "image/jpeg"), Quality.MEDIUM) as PhotoPlan.Encode
        assertTrue(plan.height > 1700)
    }

    @Test fun `light, tiny and unknown photos are left alone`() {
        fun plan(bytes: Long, w: Int, h: Int, mime: String = "image/jpeg") = Planner.photo(PhotoFacts(bytes, w, h, mime), Quality.MEDIUM)
        assertEquals(PhotoPlan.Leave(Skip.LIGHT), plan(900_000, 2592, 1944))
        assertEquals(PhotoPlan.Leave(Skip.SMALL), plan(90_000, 1600, 1200))
        assertEquals(PhotoPlan.Leave(Skip.UNSUPPORTED), plan(24_000_000, 4000, 3000, "image/x-adobe-dng"))
        assertEquals(PhotoPlan.Leave(Skip.UNSUPPORTED), plan(5_000_000, 800, 800, "image/gif"))
    }

    @Test fun `a cut off copy is noticed`() {
        assertTrue(Planner.durationsMatch(60_000, 59_400))
        assertFalse(Planner.durationsMatch(60_000, 57_000))
        assertFalse(Planner.durationsMatch(3_600_000, 3_500_000))
        assertFalse(Planner.worthKeeping(100, 0))
        assertFalse(Planner.worthKeeping(100, 85))
        assertTrue(Planner.worthKeeping(100, 40))
    }
}
