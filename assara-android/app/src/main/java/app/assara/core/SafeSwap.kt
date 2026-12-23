package app.assara.core

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/**
 * The only code that removes an original.
 *
 * Everything happens inside the original's own folder, so each step is a rename on one file
 * system. At every point in time at least one complete, playable file exists on disk.
 */
object SafeSwap {
    const val TEMP_PREFIX = ".assara-tmp-"
    const val HIDDEN_PREFIX = ".assara-orig-"
    const val KEPT_PREFIX = ".assara-keep-"

    class Swapped(val file: File, /** Where the original went, or null when it was deleted. */ val kept: File?)

    /** Where the new copy is written. A leading dot keeps it out of the gallery. */
    fun tempFor(original: File, extension: String): File =
        File(original.parentFile, TEMP_PREFIX + original.nameWithoutExtension + "." + extension)

    fun hiddenFor(original: File): File = File(original.parentFile, HIDDEN_PREFIX + original.name)

    fun originalOf(hidden: File): File =
        File(hidden.parentFile, hidden.name.removePrefix(HIDDEN_PREFIX).removePrefix(KEPT_PREFIX))

    private fun keptFor(original: File): File = free(File(original.parentFile, KEPT_PREFIX + original.name))

    fun hide(original: File): File {
        val hidden = hiddenFor(original)
        if (hidden.exists()) throw IOException("${hidden.name} already exists")
        rename(original, hidden)
        return hidden
    }

    /** Puts a hidden original back. Never overwrites anything. */
    fun unhide(hidden: File): File {
        val target = free(originalOf(hidden))
        rename(hidden, target)
        return target
    }

    /**
     * Replaces the original with [squeezed], which the caller has already verified.
     *
     * @param source the original's current place: [original] itself, or its hidden name
     * @param keep leave the original on the phone, out of the gallery's sight, instead of deleting it
     */
    fun replace(original: File, source: File, squeezed: File, keep: Boolean): Swapped {
        if (!source.exists()) throw IOException("${source.name} is gone")
        val modified = source.lastModified()
        // Without this a power cut right after the rename could leave an empty file.
        RandomAccessFile(squeezed, "rw").use { it.fd.sync() }

        val sameName = original.extension.equals(squeezed.extension, ignoreCase = true)
        val target = when {
            sameName && source == original -> original
            sameName -> free(original)
            else -> free(File(original.parentFile, original.nameWithoutExtension + "." + squeezed.extension))
        }
        var kept: File? = null
        if (keep && source == target) {
            // The name has to be free first. A kept file with nothing in its old place is put back on the next start.
            kept = keptFor(original)
            rename(source, kept)
            try {
                rename(squeezed, target)
            } catch (e: IOException) {
                rename(kept, source)
                throw e
            }
        } else {
            rename(squeezed, target) // atomic; when target == original this is also the delete
        }
        if (modified > 0) target.setLastModified(modified)
        if (source != target && source.exists()) {
            val gone = if (keep) source.renameTo(keptFor(original).also { kept = it }) else source.delete()
            if (!gone) {
                // Both copies are intact. Drop ours so the user is not left with a duplicate.
                target.delete()
                throw IOException("Could not move ${source.name} away")
            }
        }
        return Swapped(target, kept)
    }

    /** A swap that was cut off after the small copy got its name: the original still has to be set aside. */
    fun setAside(hidden: File): File = keptFor(originalOf(hidden)).also { rename(hidden, it) }

    /**
     * Brings a kept original back.
     *
     * @param small the small copy to remove, or null when it is gone or the user has changed it since
     */
    fun restore(kept: File, original: File, small: File?): File {
        if (!kept.exists()) throw IOException("${kept.name} is gone")
        if (small == original) {
            rename(kept, original) // atomic, and takes the small copy's place
            return original
        }
        val target = free(original)
        rename(kept, target)
        small?.delete()
        return target
    }

    fun free(wanted: File): File {
        if (!wanted.exists()) return wanted
        var n = 1
        while (true) {
            val candidate = File(
                wanted.parentFile,
                "${wanted.nameWithoutExtension}_$n" + if (wanted.extension.isEmpty()) "" else ".${wanted.extension}",
            )
            if (!candidate.exists()) return candidate
            n++
        }
    }

    private fun rename(from: File, to: File) {
        if (!from.renameTo(to)) throw IOException("Could not rename ${from.name} to ${to.name}")
    }
}
