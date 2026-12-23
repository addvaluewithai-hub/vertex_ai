package app.assara.core

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** How hard to squeeze. Bitrates are HEVC, 30 fps, 16:9 at [videoShortSide]. */
enum class Quality(
    val videoShortSide: Int,
    val videoBitrate: Int,
    val photoPixels: Int,
    val jpegQuality: Int,
) {
    CLEAR(videoShortSide = 1080, videoBitrate = 4_000_000, photoPixels = 8_000_000, jpegQuality = 82),
    MEDIUM(videoShortSide = 720, videoBitrate = 1_900_000, photoPixels = 5_000_000, jpegQuality = 78),
    STRONG(videoShortSide = 540, videoBitrate = 950_000, photoPixels = 3_100_000, jpegQuality = 72),
}

/** Why a file was left exactly as it was. Stored by name in the database. */
enum class Skip { CHOSEN, LIGHT, SMALL, SLOW_MOTION, MOTION_PHOTO, PANORAMA_360, TRANSPARENT, UNSUPPORTED }

data class VideoFacts(
    val bytes: Long,
    val width: Int,
    val height: Int,
    val durationMs: Long,
    /** Average frame rate, 0 when unknown. */
    val fps: Float = 0f,
    /** Sensor frame rate recorded by the camera app for slow motion, 0 when absent. */
    val captureFps: Float = 0f,
)

sealed interface VideoPlan {
    data class Leave(val why: Skip) : VideoPlan
    data class Encode(
        /** Null when the picture is already small enough and only the bitrate changes. */
        val shortSide: Int?,
        val bitrate: Int,
        /** Null when the frame rate is kept. */
        val dropToFps: Float?,
        val estimatedBytes: Long,
    ) : VideoPlan
}

data class PhotoFacts(val bytes: Long, val width: Int, val height: Int, val mime: String)

sealed interface PhotoPlan {
    data class Leave(val why: Skip) : PhotoPlan
    data class Encode(val width: Int, val height: Int, val estimatedBytes: Long) : PhotoPlan
}

object Planner {
    private const val AUDIO_BITS_PER_SECOND = 160_000L
    private const val JPEG_BYTES_PER_PIXEL = 0.18
    private const val MIN_VIDEO_BYTES = 1_000_000L
    private const val MIN_PHOTO_BYTES = 250_000L

    /** A squeezed copy is only worth keeping when it is at least this much smaller. */
    private const val KEEP_BELOW = 0.80

    /** HEVC needs roughly this much less than H.264 for the same picture. */
    const val H264_FACTOR = 1.6

    fun video(v: VideoFacts, q: Quality): VideoPlan {
        if (v.bytes < MIN_VIDEO_BYTES) return VideoPlan.Leave(Skip.SMALL)
        if (v.captureFps >= 100f || v.fps >= 100f) return VideoPlan.Leave(Skip.SLOW_MOTION)
        val short = min(v.width, v.height)
        val long = max(v.width, v.height)
        if (short <= 0 || v.durationMs <= 0) return VideoPlan.Leave(Skip.UNSUPPORTED)

        val outShort = min(short, q.videoShortSide)
        val scale = outShort.toDouble() / short
        val outPixels = outShort * (long * scale)
        val refPixels = q.videoShortSide * (q.videoShortSide * 16.0 / 9.0)
        // Small pictures need more bits per pixel, hence the exponent below 1.
        val wanted = q.videoBitrate * (outPixels / refPixels).pow(0.8)

        val sourceBits = v.bytes * 8_000.0 / v.durationMs
        val sourceVideoBits = max(sourceBits - AUDIO_BITS_PER_SECOND, sourceBits * 0.5)
        if (wanted > sourceVideoBits * 0.7) return VideoPlan.Leave(Skip.LIGHT)

        val bitrate = wanted.roundToInt()
        return VideoPlan.Encode(
            shortSide = q.videoShortSide.takeIf { short > it },
            bitrate = bitrate,
            // 60 -> 30 and 50 -> 25 keep an even cadence.
            dropToFps = if (v.fps > 33f) (if (v.fps in 48f..52f) 25f else 30f) else null,
            estimatedBytes = (bitrate + AUDIO_BITS_PER_SECOND) * v.durationMs / 8_000,
        )
    }

    fun photo(p: PhotoFacts, q: Quality): PhotoPlan {
        if (p.mime !in SQUEEZABLE_IMAGES) return PhotoPlan.Leave(Skip.UNSUPPORTED)
        if (p.bytes < MIN_PHOTO_BYTES) return PhotoPlan.Leave(Skip.SMALL)
        if (p.width <= 0 || p.height <= 0) return PhotoPlan.Leave(Skip.UNSUPPORTED)

        val pixels = p.width.toDouble() * p.height
        val aspect = max(p.width, p.height).toDouble() / min(p.width, p.height)
        // A panorama squeezed to 5 MP would lose nearly all of its height.
        val budget = q.photoPixels * (if (aspect > 2.6) 3.0 else 1.0)
        val scale = min(1.0, sqrt(budget / pixels))
        val w = max(1, (p.width * scale).roundToInt())
        val h = max(1, (p.height * scale).roundToInt())
        val estimate = (w.toDouble() * h * JPEG_BYTES_PER_PIXEL).toLong()
        if (estimate > p.bytes * KEEP_BELOW) return PhotoPlan.Leave(Skip.LIGHT)
        return PhotoPlan.Encode(w, h, estimate)
    }

    /** For the settings page: a minute of 16:9 video, and one ordinary photo. */
    fun videoMinuteBytes(q: Quality): Long = (q.videoBitrate + AUDIO_BITS_PER_SECOND) * 60 / 8
    fun photoBytes(q: Quality): Long = (q.photoPixels * JPEG_BYTES_PER_PIXEL).toLong()

    fun worthKeeping(before: Long, after: Long): Boolean = after > 0 && after < before * KEEP_BELOW

    /** Copies of the same clip may differ by an audio tail or one frame, never by more than this. */
    fun durationsMatch(beforeMs: Long, afterMs: Long): Boolean {
        val slack = max(1_000L, beforeMs / 50)
        return kotlin.math.abs(beforeMs - afterMs) <= slack
    }

    val SQUEEZABLE_IMAGES = setOf("image/jpeg", "image/jpg", "image/heic", "image/heif", "image/png")
}
