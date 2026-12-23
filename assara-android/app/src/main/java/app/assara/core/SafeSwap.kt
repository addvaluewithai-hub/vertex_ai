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

    /** Where the new copy is written. A leading dot keeps it out of the gallery. */
    fun tempFor(original: File, extension: String): File =
        File(original.parentFile, TEMP_PREFIX + original.nameWithoutExtension + "." + extension)

    fun hiddenFor(original: File): File = File(original.parentFile, HIDDEN_PREFIX + original.name)

    fun originalOf(hidden: File): File =
        File(hidden.parentFile, hidden.name.removePrefix(HIDDEN_PREFIX))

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
     * @return the final file
     */
    fun replace(original: File, source: File, squeezed: File): File {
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
        rename(squeezed, target) // atomic; when target == original this is also the delete
        if (modified > 0) target.setLastModified(modified)
        if (source != target && source.exists() && !source.delete()) {
            // Both copies are intact. Drop ours so the user is not left with a duplicate.
            target.delete()
            throw IOException("Could not remove ${source.name}")
        }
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
