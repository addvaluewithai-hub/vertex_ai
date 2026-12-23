package app.assara.media

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import app.assara.core.PhotoFacts
import app.assara.core.PhotoPlan
import app.assara.core.Planner
import app.assara.core.VideoFacts
import app.assara.core.VideoPlan
import app.assara.data.Item
import app.assara.data.ItemDao
import app.assara.data.Kind
import app.assara.data.Settings
import app.assara.data.State
import java.io.File

data class Folder(val path: String, val name: String, val files: Int, val bytes: Long)

/** Reads the phone's media library and keeps the queue in step with it. */
class MediaIndex(private val context: Context, private val dao: ItemDao) {

    private class Row(
        val path: String, val bytes: Long, val addedMs: Long, val modifiedMs: Long,
        val mime: String, val width: Int, val height: Int, val durationMs: Long,
    )

    /**
     * @param sinceMs only look at rows added or changed after this time; 0 reads everything and
     *   also drops queue entries whose file is gone
     */
    suspend fun sync(settings: Settings, sinceMs: Long = 0) {
        val rows = buildList {
            if (settings.videos) addAll(query(Kind.VIDEO, sinceMs).map { Kind.VIDEO to it })
            if (settings.photos) addAll(query(Kind.PHOTO, sinceMs).map { Kind.PHOTO to it })
        }
        val full = sinceMs == 0L
        val known = if (full) dao.known().associateBy { it.path }
        else rows.mapNotNull { dao.known(it.second.path) }.associateBy { it.path }

        val now = System.currentTimeMillis()
        val fresh = mutableListOf<Item>()
        for ((kind, row) in rows) {
            val file = File(row.path)
            val folder = file.parent ?: continue
            if (!settings.includes(folder)) continue
            val before = known[row.path]
            if (before != null && (before.bytes == row.bytes || before.hiddenPath != null)) continue
            // Right after a swap the library still tells the old size. The file itself does not.
            if (before != null && before.bytes == file.length()) continue
            fresh += judge(kind, row, folder, settings, now)
        }
        if (fresh.isNotEmpty()) dao.learn(fresh)

        if (full) {
            val present = rows.mapTo(HashSet()) { it.second.path }
            known.values
                .filter { it.state == State.WAITING && it.hiddenPath == null && it.path !in present }
                .forEach { dao.removeGone(it.path) }
        }
    }

    private fun judge(kind: Kind, row: Row, folder: String, s: Settings, now: Long): Item {
        val item = Item(
            path = row.path, kind = kind, folder = folder,
            bytes = row.bytes, originalBytes = row.bytes, estimatedBytes = row.bytes,
            modifiedMs = row.modifiedMs,
            fresh = s.setupAt in 1..row.addedMs,
        )
        // A first guess from the library's own numbers, so the totals on screen are honest before
        // anything is opened. The file itself is measured again right before the work starts.
        return when (kind) {
            Kind.VIDEO -> {
                if (row.durationMs <= 0 || row.width <= 0) return item
                when (val plan = Planner.video(VideoFacts(row.bytes, row.width, row.height, row.durationMs), s.quality)) {
                    is VideoPlan.Leave -> item.copy(state = State.SKIPPED, reason = plan.why.name, finishedAt = now)
                    is VideoPlan.Encode -> item.copy(estimatedBytes = plan.estimatedBytes)
                }
            }
            Kind.PHOTO -> {
                if (row.width <= 0) return item
                when (val plan = Planner.photo(PhotoFacts(row.bytes, row.width, row.height, row.mime), s.quality)) {
                    is PhotoPlan.Leave -> item.copy(state = State.SKIPPED, reason = plan.why.name, finishedAt = now)
                    is PhotoPlan.Encode -> item.copy(estimatedBytes = plan.estimatedBytes)
                }
            }
        }
    }

    fun folders(): List<Folder> =
        (query(Kind.VIDEO, 0) + query(Kind.PHOTO, 0))
            .groupBy { File(it.path).parent.orEmpty() }
            .map { (path, rows) -> Folder(path, File(path).name, rows.size, rows.sumOf { it.bytes }) }
            .sortedWith(compareByDescending<Folder> { Settings.isCameraFolder(it.path) }.thenByDescending { it.bytes })

    @Suppress("DEPRECATION") // DATA is the only column that gives a path, and this app works on paths.
    private fun query(kind: Kind, sinceMs: Long): List<Row> {
        val columns = buildList {
            add(MediaStore.MediaColumns.DATA)
            add(MediaStore.MediaColumns.SIZE)
            add(MediaStore.MediaColumns.DATE_ADDED)
            add(MediaStore.MediaColumns.DATE_MODIFIED)
            add(MediaStore.MediaColumns.MIME_TYPE)
            add(MediaStore.MediaColumns.WIDTH)
            add(MediaStore.MediaColumns.HEIGHT)
            if (kind == Kind.VIDEO) add(MediaStore.Video.VideoColumns.DURATION)
        }
        val where = buildList {
            add("${MediaStore.MediaColumns.SIZE} > 0")
            if (Build.VERSION.SDK_INT >= 29) add("${MediaStore.MediaColumns.IS_PENDING} = 0")
            if (Build.VERSION.SDK_INT >= 30) add("${MediaStore.MediaColumns.IS_TRASHED} = 0")
            if (sinceMs > 0) {
                val s = sinceMs / 1000
                add("(${MediaStore.MediaColumns.DATE_ADDED} >= $s OR ${MediaStore.MediaColumns.DATE_MODIFIED} >= $s)")
            }
        }.joinToString(" AND ")

        val rows = mutableListOf<Row>()
        context.contentResolver.query(uri(kind), columns.toTypedArray(), where, null, null)?.use { c ->
            while (c.moveToNext()) {
                val path = c.getString(0) ?: continue
                if ("/." in path) continue // hidden files and folders, including our own
                rows += Row(
                    path = path,
                    bytes = c.getLong(1),
                    addedMs = c.getLong(2) * 1000,
                    modifiedMs = c.getLong(3) * 1000,
                    mime = c.getString(4).orEmpty(),
                    width = c.getInt(5),
                    height = c.getInt(6),
                    durationMs = if (kind == Kind.VIDEO) c.getLong(7) else 0,
                )
            }
        }
        return rows
    }

    companion object {
        fun uri(kind: Kind): Uri = when (kind) {
            Kind.VIDEO -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            Kind.PHOTO -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }
    }
}
