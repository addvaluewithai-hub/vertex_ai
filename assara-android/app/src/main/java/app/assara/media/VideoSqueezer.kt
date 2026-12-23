package app.assara.media

import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever as Mmr
import android.net.Uri
import android.os.Build
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.Metadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.container.Mp4LocationData
import androidx.media3.container.Mp4TimestampData
import androidx.media3.effect.FrameDropEffect
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.InAppMp4Muxer
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import app.assara.core.Planner
import app.assara.core.VideoFacts
import app.assara.core.VideoPlan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToInt

class VideoProbe(
    val facts: VideoFacts,
    val hasAudio: Boolean,
    val takenAtMs: Long?,
    val location: Pair<Float, Float>?,
    val hdr: Boolean,
)

@OptIn(UnstableApi::class)
class VideoSqueezer(private val context: Context) {

    /** Null when the phone itself cannot read the file. */
    fun probe(file: File): VideoProbe? = runCatching {
        LookAlike.retriever(file) { r ->
            if (r.extractMetadata(Mmr.METADATA_KEY_HAS_VIDEO) != "yes") return@retriever null
            val duration = r.long(Mmr.METADATA_KEY_DURATION)
            val frames = if (Build.VERSION.SDK_INT >= 28) r.long(Mmr.METADATA_KEY_VIDEO_FRAME_COUNT) else 0
            val transfer = if (Build.VERSION.SDK_INT >= 30) r.long(Mmr.METADATA_KEY_COLOR_TRANSFER).toInt() else 0
            VideoProbe(
                facts = VideoFacts(
                    bytes = file.length(),
                    width = r.long(Mmr.METADATA_KEY_VIDEO_WIDTH).toInt(),
                    height = r.long(Mmr.METADATA_KEY_VIDEO_HEIGHT).toInt(),
                    durationMs = duration,
                    fps = if (frames > 0 && duration > 0) frames * 1000f / duration else trackFps(file),
                    captureFps = r.extractMetadata(Mmr.METADATA_KEY_CAPTURE_FRAMERATE)?.toFloatOrNull() ?: 0f,
                ),
                hasAudio = r.extractMetadata(Mmr.METADATA_KEY_HAS_AUDIO) == "yes",
                takenAtMs = parseDate(r.extractMetadata(Mmr.METADATA_KEY_DATE)),
                location = parseLocation(r.extractMetadata(Mmr.METADATA_KEY_LOCATION)),
                hdr = transfer == MediaFormat.COLOR_TRANSFER_ST2084 || transfer == MediaFormat.COLOR_TRANSFER_HLG,
            )
        }
    }.getOrNull()

    /** Writes the small copy to [output]. Cancelling the coroutine stops the encoder. */
    suspend fun encode(
        input: File, output: File, probe: VideoProbe, plan: VideoPlan.Encode,
        hevc: Boolean, onProgress: (Float) -> Unit,
    ): ExportResult = withContext(Dispatchers.Main) {
        coroutineScope {
            val effects = buildList<Effect> {
                plan.dropToFps?.let { add(FrameDropEffect.createDefaultFrameDropEffect(it)) }
                plan.shortSide?.let { add(Presentation.createForShortSide(it)) }
            }
            val item = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(input)))
                .setEffects(Effects(emptyList(), effects))
                .build()
            val composition = Composition.Builder(EditedMediaItemSequence.Builder(item).build())
                .setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
                .build()

            val bitrate = if (hevc) plan.bitrate else (plan.bitrate * Planner.H264_FACTOR).roundToInt()
            val encoders = DefaultEncoderFactory.Builder(context)
                .setRequestedVideoEncoderSettings(
                    VideoEncoderSettings.Builder()
                        .setBitrate(bitrate)
                        .setBitrateMode(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
                        .setiFrameIntervalSeconds(3f)
                        .build(),
                )
                .setEnableFallback(true)
                .build()

            val holder = ProgressHolder()
            lateinit var transformer: Transformer
            val ticker = launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                while (true) {
                    if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                        onProgress(holder.progress.coerceAtMost(99) / 100f) // checking the copy comes after
                    }
                    delay(700)
                }
            }
            try {
                suspendCancellableCoroutine { cont ->
                    transformer = Transformer.Builder(context)
                        .setVideoMimeType(if (hevc) MimeTypes.VIDEO_H265 else MimeTypes.VIDEO_H264)
                        .setEncoderFactory(encoders)
                        .setMuxerFactory(InAppMp4Muxer.Factory { it.keepOrigins(probe) }.setAttemptStreamableOutputEnabled(false))
                        // The default gives up after ten quiet seconds, too short for a hot, busy phone.
                        .setMaxDelayBetweenMuxerSamplesMs(120_000)
                        .addListener(object : Transformer.Listener {
                            override fun onCompleted(composition: Composition, result: ExportResult) {
                                if (cont.isActive) cont.resume(result)
                            }

                            override fun onError(composition: Composition, result: ExportResult, e: ExportException) {
                                if (cont.isActive) cont.resumeWithException(e)
                            }
                        })
                        .build()
                    cont.invokeOnCancellation {
                        // Runs on whichever thread cancelled; the transformer only accepts its own.
                        android.os.Handler(android.os.Looper.getMainLooper()).post { transformer.cancel() }
                    }
                    transformer.start(composition, output.path)
                    ticker.start()
                }
            } finally {
                ticker.cancel()
            }
        }
    }

    /** True only when [output] is a complete, playable copy of [input]. */
    fun verify(input: File, before: VideoProbe, output: File): Boolean {
        val after = probe(output) ?: return false
        if (!Planner.durationsMatch(before.facts.durationMs, after.facts.durationMs)) return false
        if (before.hasAudio != after.hasAudio) return false
        // Tone mapping shifts the colours of HDR clips, so they get more room.
        val limit = if (before.hdr) 75f else 40f
        val difference = runCatching {
            LookAlike.videoDifference(input, output, before.facts.durationMs)
        }.getOrNull() ?: return false
        return difference <= limit
    }

    /** Gallery apps sort by the date inside the file, so it has to survive, and so does the place. */
    private fun MutableSet<Metadata.Entry>.keepOrigins(probe: VideoProbe) {
        probe.takenAtMs?.let { ms ->
            removeAll { it is Mp4TimestampData }
            val t = Mp4TimestampData.unixTimeToMp4TimeSeconds(ms)
            add(Mp4TimestampData(t, t))
        }
        probe.location?.let { (lat, lon) ->
            removeAll { it is Mp4LocationData }
            add(Mp4LocationData(lat, lon))
        }
    }

    private fun Mmr.long(key: Int) = extractMetadata(key)?.toLongOrNull() ?: 0L

    private fun trackFps(file: File): Float {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(file.path)
            (0 until extractor.trackCount).map { extractor.getTrackFormat(it) }
                .firstOrNull { it.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/") }
                ?.let { if (it.containsKey(MediaFormat.KEY_FRAME_RATE)) it.getInteger(MediaFormat.KEY_FRAME_RATE).toFloat() else 0f }
                ?: 0f
        } catch (_: Exception) {
            0f
        } finally {
            extractor.release()
        }
    }

    companion object {
        /** Only a hardware HEVC encoder is fast and cool enough to run in the background. */
        val hasHevcEncoder: Boolean by lazy {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { info ->
                info.isEncoder &&
                    info.supportedTypes.any { it.equals(MimeTypes.VIDEO_H265, ignoreCase = true) } &&
                    if (Build.VERSION.SDK_INT >= 29) info.isHardwareAccelerated
                    else !info.name.startsWith("OMX.google.") && !info.name.startsWith("c2.android.")
            }
        }

        /** "20260718T142530.000Z", always UTC. Cameras without a clock write 1904 or 1970. */
        fun parseDate(text: String?): Long? {
            if (text == null) return null
            val ms = runCatching {
                SimpleDateFormat("yyyyMMdd'T'HHmmss", Locale.US)
                    .apply { timeZone = TimeZone.getTimeZone("UTC") }
                    .parse(text.take(15))?.time
            }.getOrNull() ?: return null
            return ms.takeIf { it > 946_684_800_000L }
        }

        /** ISO 6709, for example "+30.0444+031.2357/" */
        fun parseLocation(text: String?): Pair<Float, Float>? {
            val m = Regex("""^([+-]\d+(?:\.\d+)?)([+-]\d+(?:\.\d+)?)""").find(text ?: return null) ?: return null
            val lat = m.groupValues[1].toFloat()
            val lon = m.groupValues[2].toFloat()
            return (lat to lon).takeIf { lat in -90f..90f && lon in -180f..180f }
        }
    }
}
