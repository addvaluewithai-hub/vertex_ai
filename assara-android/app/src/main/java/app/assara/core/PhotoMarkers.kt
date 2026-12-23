package app.assara.core

import java.io.File
import java.io.InputStream

/** Looks for things hidden inside a photo that re-encoding would silently throw away. */
object PhotoMarkers {
    private val MOTION = listOf(
        "MotionPhoto=\"1\"", "MicroVideo=\"1\"", // XMP written by Google, Xiaomi, Oppo, newer Samsung
        "MotionPhoto>1<", "MicroVideo>1<",
        "MotionPhoto_Data", // Samsung trailer
    )
    private val SPHERE = listOf("GPano:ProjectionType", "equirectangular")

    fun find(file: File): Skip? = file.inputStream().use { find(it) }

    fun find(input: InputStream): Skip? {
        val motion = MOTION.map { it.toByteArray(Charsets.US_ASCII) }
        val sphere = SPHERE.map { it.toByteArray(Charsets.US_ASCII) }
        val overlap = (motion + sphere).maxOf { it.size } - 1
        val buffer = ByteArray(256 * 1024)
        var kept = 0
        while (true) {
            val read = input.read(buffer, kept, buffer.size - kept)
            if (read < 0) return null
            val end = kept + read
            if (motion.any { buffer.contains(it, end) }) return Skip.MOTION_PHOTO
            if (sphere.any { buffer.contains(it, end) }) return Skip.PANORAMA_360
            // Keep the tail so a marker split across two reads is still seen.
            kept = minOf(overlap, end)
            System.arraycopy(buffer, end - kept, buffer, 0, kept)
        }
    }

    private fun ByteArray.contains(needle: ByteArray, end: Int): Boolean {
        val first = needle[0]
        var i = 0
        val last = end - needle.size
        while (i <= last) {
            if (this[i] == first) {
                var j = 1
                while (j < needle.size && this[i + j] == needle[j]) j++
                if (j == needle.size) return true
            }
            i++
        }
        return false
    }
}
