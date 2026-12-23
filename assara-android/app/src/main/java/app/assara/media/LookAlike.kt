package app.assara.media

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import java.io.File
import kotlin.math.abs

/** Compares two pictures coarsely. Catches the green, black or scrambled output of a faulty encoder. */
object LookAlike {
    private const val GRID = 12

    /** Mean difference per channel, 0..255. */
    fun difference(a: Bitmap, b: Bitmap): Float {
        val x = shrink(a)
        val y = shrink(b)
        var sum = 0L
        for (i in x.indices) {
            sum += abs((x[i] shr 16 and 0xff) - (y[i] shr 16 and 0xff))
            sum += abs((x[i] shr 8 and 0xff) - (y[i] shr 8 and 0xff))
            sum += abs((x[i] and 0xff) - (y[i] and 0xff))
        }
        return sum / (x.size * 3f)
    }

    private fun shrink(source: Bitmap): IntArray {
        // Halving step by step averages the pixels, a single jump would only sample a few of them.
        var b = if (source.config == Bitmap.Config.HARDWARE) source.copy(Bitmap.Config.ARGB_8888, false) else source
        while (b.width > GRID * 4 && b.height > GRID * 4) {
            b = Bitmap.createScaledBitmap(b, b.width / 2, b.height / 2, true)
        }
        b = Bitmap.createScaledBitmap(b, GRID, GRID, true)
        return IntArray(GRID * GRID).also { b.getPixels(it, 0, GRID, 0, 0, GRID, GRID) }
    }

    /** The largest difference over the start, middle and end of two videos, or null if a frame is missing. */
    fun videoDifference(before: File, after: File, durationMs: Long): Float? =
        retriever(before) { a ->
            retriever(after) { b ->
                listOf(0.05, 0.5, 0.9).maxOfOrNull { part ->
                    val at = (durationMs * 1000 * part).toLong()
                    val x = frame(a, at) ?: return@retriever null
                    val y = frame(b, at) ?: return@retriever null
                    difference(x, y)
                }
            }
        }

    private fun frame(r: MediaMetadataRetriever, atUs: Long): Bitmap? =
        if (android.os.Build.VERSION.SDK_INT >= 27) {
            r.getScaledFrameAtTime(atUs, MediaMetadataRetriever.OPTION_CLOSEST, 192, 192)
        } else {
            r.getFrameAtTime(atUs, MediaMetadataRetriever.OPTION_CLOSEST)
        }

    inline fun <T> retriever(file: File, block: (MediaMetadataRetriever) -> T): T {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(file.path)
            return block(r)
        } finally {
            r.release()
        }
    }
}
