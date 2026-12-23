package app.assara

import app.assara.core.SafeSwap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class SafeSwapTest {
    @get:Rule val folder = TemporaryFolder()

    private fun file(name: String, text: String) = File(folder.root, name).apply { writeText(text) }
    private fun names() = folder.root.list()!!.sorted()

    @Test fun `the small copy takes the original's name and date`() {
        val original = file("VID_1.mp4", "large").apply { setLastModified(1_600_000_000_000) }
        val temp = SafeSwap.tempFor(original, "mp4").apply { writeText("small") }
        val result = SafeSwap.replace(original, original, temp)
        assertEquals(original, result)
        assertEquals("small", result.readText())
        assertEquals(1_600_000_000_000, result.lastModified())
        assertEquals(listOf("VID_1.mp4"), names())
    }

    @Test fun `a new extension removes the original and never touches a neighbour`() {
        val original = file("IMG_1.heic", "large")
        file("IMG_1.jpg", "someone else's")
        val temp = SafeSwap.tempFor(original, "jpg").apply { writeText("small") }
        val result = SafeSwap.replace(original, original, temp)
        assertEquals("IMG_1_1.jpg", result.name)
        assertEquals("someone else's", File(folder.root, "IMG_1.jpg").readText())
        assertEquals(listOf("IMG_1.jpg", "IMG_1_1.jpg"), names())
    }

    @Test fun `a hidden original is replaced and gone`() {
        val original = file("VID_2.mp4", "large").apply { setLastModified(1_500_000_000_000) }
        val hidden = SafeSwap.hide(original)
        assertFalse(original.exists())
        val temp = SafeSwap.tempFor(original, "mp4").apply { writeText("small") }
        assertEquals(original, SafeSwap.replace(original, hidden, temp))
        assertEquals(1_500_000_000_000, original.lastModified())
        assertEquals(listOf("VID_2.mp4"), names())
    }

    @Test fun `unhiding brings the same file back and overwrites nothing`() {
        val hidden = SafeSwap.hide(file("VID_3.mp4", "large"))
        file("VID_3.mp4", "newer")
        assertEquals("VID_3_1.mp4", SafeSwap.unhide(hidden).name)
        assertEquals("newer", File(folder.root, "VID_3.mp4").readText())
        assertEquals("large", File(folder.root, "VID_3_1.mp4").readText())
    }

    @Test fun `the original survives when there is nothing to replace it with`() {
        val original = file("VID_4.mp4", "large")
        val temp = SafeSwap.tempFor(original, "mp4") // never written
        assertThrows(IOException::class.java) {
            temp.parentFile!!.setWritable(true)
            SafeSwap.replace(original, original, File(folder.root, "missing/none.mp4"))
        }
        assertEquals("large", original.readText())
        assertTrue(names().contains("VID_4.mp4"))
    }

    @Test fun `working files are hidden from the gallery`() {
        val original = File(folder.root, "VID_5.mp4")
        assertTrue(SafeSwap.tempFor(original, "mp4").name.startsWith("."))
        assertTrue(SafeSwap.hiddenFor(original).name.startsWith("."))
        assertEquals(original, SafeSwap.originalOf(SafeSwap.hiddenFor(original)))
    }
}
