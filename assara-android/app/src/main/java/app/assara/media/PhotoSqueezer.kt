package app.assara.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.exifinterface.media.ExifInterface
import app.assara.core.PhotoFacts
import app.assara.core.PhotoPlan
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

class PhotoSqueezer {

    fun probe(file: File): PhotoFacts? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, o)
        if (o.outWidth <= 0 || o.outMimeType == null) return null
        return PhotoFacts(file.length(), o.outWidth, o.outHeight, o.outMimeType)
    }

    sealed interface Result {
        data object Ok : Result
        data object Transparent : Result
        data object Unreadable : Result
        data object LooksWrong : Result
    }

    fun encode(input: File, output: File, facts: PhotoFacts, plan: PhotoPlan.Encode, jpegQuality: Int): Result {
        // HEIC keeps its rotation outside EXIF, so those pixels are turned upright here. A JPEG keeps
        // its pixels as they are and its orientation tag is copied.
        val turned = Build.VERSION.SDK_INT >= 28 && (facts.mime == "image/heic" || facts.mime == "image/heif")
        val full = (if (turned) decodeUpright(input, plan.width * plan.height) else decode(input, plan.width, plan.height))
            ?: return Result.Unreadable
        if (full.hasAlpha() && isSeeThrough(full)) return Result.Transparent
        val small = if (!turned && full.width > plan.width) {
            Bitmap.createScaledBitmap(full, plan.width, plan.height, true)
        } else {
            full
        }
        // An HDR gain map would double the file and does not survive being rewritten.
        if (Build.VERSION.SDK_INT >= 34) small.gainmap = null

        FileOutputStream(output).use { out ->
            if (!small.compress(Bitmap.CompressFormat.JPEG, jpegQuality, out)) return Result.Unreadable
        }
        copyExif(input, output, turned, small.width, small.height)
        return if (looksSame(input, output, small)) Result.Ok else Result.LooksWrong
    }

    /** Compares the two files the way a gallery shows them, so a picture lying on its side fails too. */
    private fun looksSame(input: File, output: File, small: Bitmap): Boolean {
        if (Build.VERSION.SDK_INT < 28) {
            val written = decode(output, small.width / 4, small.height / 4) ?: return false
            return LookAlike.difference(small, written) <= MAX_DIFFERENCE
        }
        val before = decodeUpright(input, CHECK_PIXELS) ?: return false
        val after = decodeUpright(output, CHECK_PIXELS) ?: return false
        val shape = (before.width.toFloat() / before.height) / (after.width.toFloat() / after.height)
        return shape in 0.97f..1.03f && LookAlike.difference(before, after) <= MAX_DIFFERENCE
    }

    /** Applies whatever rotation the file asks for and returns at most [pixels] pixels. */
    @RequiresApi(28)
    private fun decodeUpright(file: File, pixels: Int): Bitmap? = try {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
            val scale = min(1.0, sqrt(pixels.toDouble() / info.size.width / info.size.height))
            decoder.setTargetSize(
                max(1, (info.size.width * scale).roundToInt()), max(1, (info.size.height * scale).roundToInt()),
            )
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
        }
    } catch (_: IOException) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }

    private fun decode(file: File, wantWidth: Int, wantHeight: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0) return null
        var sample = 1
        val have = max(bounds.outWidth, bounds.outHeight)
        val want = max(1, max(wantWidth, wantHeight))
        while (have / (sample * 2) >= want) sample *= 2
        return try {
            BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply {
                inSampleSize = sample
                // Old viewers ignore wide-gamut profiles and would show washed-out colours.
                inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)
            })
        } catch (_: OutOfMemoryError) {
            null
        }
    }

    private fun isSeeThrough(b: Bitmap): Boolean {
        val row = IntArray(b.width)
        for (y in 0 until b.height step 4) {
            b.getPixels(row, 0, b.width, 0, y, b.width, 1)
            if (row.any { it ushr 24 < 250 }) return true
        }
        return false
    }

    private fun copyExif(input: File, output: File, turned: Boolean, width: Int, height: Int) {
        val from = runCatching { ExifInterface(input) }.getOrNull() ?: return
        val to = ExifInterface(output)
        var any = false
        for (tag in KEPT_TAGS) {
            from.getAttribute(tag)?.let { to.setAttribute(tag, it); any = true }
        }
        val orientation = from.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_UNDEFINED)
        if (!turned && orientation != ExifInterface.ORIENTATION_UNDEFINED) {
            to.setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
            any = true
        }
        if (!any) return
        to.setAttribute(ExifInterface.TAG_PIXEL_X_DIMENSION, width.toString())
        to.setAttribute(ExifInterface.TAG_PIXEL_Y_DIMENSION, height.toString())
        to.saveAttributes()
    }

    private companion object {
        const val CHECK_PIXELS = 256 * 256
        const val MAX_DIFFERENCE = 25f

        val KEPT_TAGS = listOf(
            ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED,
            ExifInterface.TAG_OFFSET_TIME, ExifInterface.TAG_OFFSET_TIME_ORIGINAL, ExifInterface.TAG_OFFSET_TIME_DIGITIZED,
            ExifInterface.TAG_SUBSEC_TIME, ExifInterface.TAG_SUBSEC_TIME_ORIGINAL, ExifInterface.TAG_SUBSEC_TIME_DIGITIZED,
            ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF,
            ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF,
            ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF,
            ExifInterface.TAG_GPS_DATESTAMP, ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_PROCESSING_METHOD,
            ExifInterface.TAG_GPS_IMG_DIRECTION, ExifInterface.TAG_GPS_IMG_DIRECTION_REF,
            ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_SOFTWARE,
            ExifInterface.TAG_ARTIST, ExifInterface.TAG_COPYRIGHT,
            ExifInterface.TAG_IMAGE_DESCRIPTION, ExifInterface.TAG_USER_COMMENT,
            ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
            ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM,
            ExifInterface.TAG_FLASH, ExifInterface.TAG_WHITE_BALANCE, ExifInterface.TAG_EXPOSURE_BIAS_VALUE,
            ExifInterface.TAG_METERING_MODE, ExifInterface.TAG_LENS_MODEL,
        )
    }
}
