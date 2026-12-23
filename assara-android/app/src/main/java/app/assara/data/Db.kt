package app.assara.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow
import java.io.File

enum class Kind { VIDEO, PHOTO }

enum class State { WAITING, DONE, SKIPPED, FAILED }

@Entity(tableName = "items", indices = [Index("state", "fresh", "kind"), Index("finishedAt")])
data class Item(
    @PrimaryKey val path: String,
    val kind: Kind,
    val folder: String,
    /** Size on disk right now. A different size later means the file was edited. */
    val bytes: Long,
    val originalBytes: Long,
    val estimatedBytes: Long,
    val modifiedMs: Long,
    /** Shot after the app was set up, so it goes ahead of the old library. */
    val fresh: Boolean,
    val state: State = State.WAITING,
    /** [app.assara.core.Skip] name, or a [Fail] name. */
    val reason: String? = null,
    /** Counted when work begins, so a file that takes the whole app down is counted too. */
    val tries: Int = 0,
    /** Not before this time, after something went wrong. */
    val retryAt: Long = 0,
    /** Set while the original is renamed out of sight of other apps. */
    val hiddenPath: String? = null,
    val finishedAt: Long = 0,
)

/** An original that was set aside. It is deleted at [until] unless the user takes it back. */
@Entity(tableName = "kept", indices = [Index("originalPath")])
data class Kept(
    @PrimaryKey val path: String,
    val originalPath: String,
    val originalBytes: Long,
    val smallPath: String,
    val smallBytes: Long,
    val kind: Kind,
    val savedAt: Long,
    val until: Long,
)

enum class Fail { UNREADABLE, NO_SPACE, NOT_WRITABLE, LOOKS_WRONG, ENCODER, BIGGER }

data class Known(val path: String, val bytes: Long, val state: State, val hiddenPath: String?)
data class KeptTotals(val files: Int, val bytes: Long)
data class Totals(val files: Int, val before: Long, val after: Long)

@Dao
interface ItemDao {
    @Query("SELECT path, bytes, state, hiddenPath FROM items")
    suspend fun known(): List<Known>

    @Query("SELECT path, bytes, state, hiddenPath FROM items WHERE path = :path")
    suspend fun known(path: String): Known?

    @Query("SELECT * FROM items WHERE path = :path")
    suspend fun get(path: String): Item?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(items: List<Item>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(item: Item)

    /** Adds what the library reported, unless the file was hidden or finished while it was being read. */
    @Transaction
    suspend fun learn(items: List<Item>) {
        for (item in items) {
            val now = known(item.path)
            if (now == null || (now.hiddenPath == null && now.bytes != File(item.path).length())) put(item)
        }
    }

    @Query("DELETE FROM items WHERE path = :path")
    suspend fun remove(path: String)

    /** For a file the library no longer lists. One that was hidden a moment ago is not listed either. */
    @Query("DELETE FROM items WHERE path = :path AND state = 'WAITING' AND hiddenPath IS NULL")
    suspend fun removeGone(path: String)

    @Transaction
    suspend fun move(oldPath: String, item: Item) {
        if (oldPath != item.path) remove(oldPath)
        put(item)
    }

    /** A file is ready once nobody has written to it for a while. Clocks can be wrong, hence [future]. */
    @Query(
        """SELECT * FROM items WHERE state = 'WAITING' AND kind = :kind AND fresh = :fresh AND retryAt <= :now
           AND (modifiedMs < :quietSince OR modifiedMs > :future)
           ORDER BY CASE WHEN :fresh THEN -modifiedMs ELSE originalBytes END DESC LIMIT 1""",
    )
    suspend fun next(kind: Kind, fresh: Boolean, now: Long, quietSince: Long, future: Long): Item?

    @Query("SELECT * FROM items WHERE state = 'WAITING' AND kind = 'VIDEO' AND fresh = 1 AND hiddenPath IS NULL AND retryAt <= :now AND modifiedMs < :quietSince")
    suspend fun freshVisibleVideos(now: Long, quietSince: Long): List<Item>

    @Query("SELECT COUNT(*) FROM items WHERE state = 'WAITING' AND kind = :kind AND fresh = :fresh AND retryAt <= :now")
    suspend fun waiting(kind: Kind, fresh: Boolean, now: Long): Int

    @Query("SELECT COUNT(*) AS files, COALESCE(SUM(originalBytes),0) AS `before`, COALESCE(SUM(estimatedBytes),0) AS `after` FROM items WHERE state = 'WAITING' AND fresh = 0")
    fun oldWaiting(): Flow<Totals>

    @Query("SELECT COUNT(*) AS files, COALESCE(SUM(originalBytes),0) AS `before`, COALESCE(SUM(bytes),0) AS `after` FROM items WHERE state = 'DONE'")
    fun done(): Flow<Totals>

    @Query("SELECT * FROM items WHERE state != 'WAITING' AND (state != 'SKIPPED' OR fresh = 1) AND finishedAt > 0 ORDER BY finishedAt DESC LIMIT 40")
    fun recent(): Flow<List<Item>>

    @Query("SELECT * FROM items WHERE hiddenPath IS NOT NULL")
    suspend fun hidden(): List<Item>

    /** Space may have been freed since. */
    @Query("UPDATE items SET state = 'WAITING', reason = NULL, tries = 0 WHERE state = 'FAILED' AND reason = 'NO_SPACE'")
    suspend fun retryNoSpace()

    // ---- Originals set aside for a while

    @Transaction
    suspend fun swapped(oldPath: String, item: Item, kept: Kept?) {
        move(oldPath, item)
        if (kept != null) put(kept)
    }

    @Transaction
    suspend fun restored(kept: Kept, item: Item, smallGone: Boolean) {
        if (smallGone) remove(kept.smallPath)
        dropKept(kept.path)
        put(item)
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(kept: Kept)

    @Query("DELETE FROM kept WHERE path = :path")
    suspend fun dropKept(path: String)

    /** Videos first, they are the ones worth going back for. */
    @Query("SELECT * FROM kept ORDER BY CASE kind WHEN 'VIDEO' THEN 0 ELSE 1 END, savedAt DESC")
    fun kept(): Flow<List<Kept>>

    @Query("SELECT COUNT(*) AS files, COALESCE(SUM(originalBytes),0) AS bytes FROM kept")
    fun keptTotals(): Flow<KeptTotals>

    @Query("SELECT path FROM kept")
    suspend fun keptPaths(): List<String>

    @Query("SELECT * FROM kept WHERE until <= :now")
    suspend fun keptUntil(now: Long): List<Kept>

    @Query("SELECT * FROM kept WHERE originalPath = :path ORDER BY savedAt DESC LIMIT 1")
    suspend fun keptOf(path: String): Kept?

    /** After a quality or folder change every undone file is judged again, but not what the user chose by hand. */
    @Query("DELETE FROM items WHERE state != 'DONE' AND hiddenPath IS NULL AND (reason IS NULL OR reason != 'CHOSEN')")
    suspend fun forgetUndone()
}

@Database(entities = [Item::class, Kept::class], version = 1, exportSchema = false)
abstract class Db : RoomDatabase() {
    abstract fun items(): ItemDao

    companion object {
        fun open(context: Context): Db =
            Room.databaseBuilder(context, Db::class.java, "assara.db").build()
    }
}
