package app.assara.work

import android.content.ContentValues
import android.content.Context
import android.database.ContentObserver
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.MediaStore
import android.util.Log
import app.assara.core.PhotoMarkers
import app.assara.core.PhotoPlan
import app.assara.core.Planner
import app.assara.core.SafeSwap
import app.assara.core.Skip
import app.assara.core.VideoPlan
import app.assara.data.Fail
import app.assara.data.Item
import app.assara.data.ItemDao
import app.assara.data.Kind
import app.assara.data.Prefs
import app.assara.data.Settings
import app.assara.data.State
import app.assara.media.MediaIndex
import app.assara.media.PhotoSqueezer
import app.assara.media.VideoSqueezer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** One file being squeezed right now. */
data class Active(val name: String, val kind: Kind, val fresh: Boolean, val bytes: Long, val progress: Float)

data class Live(val active: Map<Kind, Active> = emptyMap(), val holds: Map<Kind, Hold> = emptyMap()) {
    val shown: Active? get() = active[Kind.VIDEO] ?: active[Kind.PHOTO]
    val hold: Hold? get() = if (active.isEmpty()) holds.values.firstOrNull() else null
}

/**
 * Finds files, decides the order and does the work, one video and one photo at a time.
 * [refresh] works on its own; the two work lanes only run between [start] and [stop].
 */
class Engine(
    private val context: Context,
    private val prefs: Prefs,
    private val dao: ItemDao,
    private val index: MediaIndex,
    private val videos: VideoSqueezer,
    private val photos: PhotoSqueezer,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val wake = Kind.entries.associateWith { Channel<Unit>(Channel.CONFLATED) }
    private val syncLock = Mutex()
    private val libraryChanged = Channel<Unit>(Channel.CONFLATED)
    private val running = ConcurrentHashMap<Kind, Pair<Item, Job>>()
    private val state = MutableStateFlow(Live())
    val live: StateFlow<Live> = state.asStateFlow()

    private var loops: Job? = null
    private var stopping: Job? = null
    @Volatile private var lastSyncMs = 0L

    private val conditions = Conditions(
        context,
        onCameraOpened = { preempt("camera opened") { it.kind == Kind.VIDEO } },
        onChange = ::conditionsChanged,
    )

    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            libraryChanged.trySend(Unit)
        }
    }

    init {
        // Settings can change while the lanes are off.
        scope.launch { watchChoices() }
    }

    @Synchronized
    fun start() {
        if (loops?.isActive == true) return
        for (kind in Kind.entries) context.contentResolver.registerContentObserver(MediaIndex.uri(kind), true, observer)
        conditions.start()
        val previous = stopping
        loops = scope.launch {
            previous?.join()
            recover()
            sync(full = true)
            launch { watchLibrary() }
            launch { watchSwitches() }
            for (kind in Kind.entries) launch { lane(kind) }
        }
    }

    @Synchronized
    fun stop() {
        val old = loops ?: return
        loops = null
        context.contentResolver.unregisterContentObserver(observer)
        conditions.stop()
        stopping = scope.launch {
            preempt("stopping") { true }
            old.cancelAndJoin()
            running.values.forEach { it.second.join() }
            state.value = Live()
            unhideAll()
        }
    }

    /** Looks at the whole library again. */
    fun refresh() {
        scope.launch { sync(full = true) }
    }

    // ---- Finding work

    private suspend fun watchLibrary() {
        while (true) {
            libraryChanged.receive()
            delay(1_200) // one shot causes a burst of changes
            sync(full = false)
            if (hideNew()) {
                delay(2_500) // a file still being written a moment ago is ready by now
                hideNew()
            }
        }
    }

    private suspend fun watchSwitches() {
        prefs.settings.collect { s ->
            preempt("switched off") { if (it.fresh) !s.squeezeNew else !s.squeezeOld }
            if (!s.hideUntilDone || !s.squeezeNew) unhideAll()
            wakeLanes()
        }
    }

    /** What counts as worth squeezing has changed, so everything not done yet is judged again. */
    private suspend fun watchChoices() {
        prefs.settings
            .map { listOf(it.videos, it.photos, it.quality, it.foldersOn, it.foldersOff, it.motionPhotos) }
            .distinctUntilChanged()
            .drop(1)
            .collect {
                preempt("settings changed") { true }
                syncLock.withLock { dao.forgetUndone() }
                sync(full = true)
            }
    }

    private suspend fun sync(full: Boolean) {
        if (!Access.files(context) || prefs.settings.value.setupAt == 0L) return
        syncLock.withLock {
            val began = System.currentTimeMillis()
            // Overlaps the previous look, so nothing slips between two of them.
            val since = if (full || lastSyncMs == 0L) 0L else lastSyncMs - 5 * 60_000
            try {
                if (full) dao.retryNoSpace()
                index.sync(prefs.settings.value, since)
                lastSyncMs = began
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Library scan failed", e)
            }
        }
        // Something just shot goes ahead of a long old video, unless that one is nearly finished.
        if (prefs.settings.value.squeezeNew && dao.waiting(Kind.VIDEO, fresh = true, System.currentTimeMillis()) > 0) {
            val done = state.value.active[Kind.VIDEO]?.progress ?: 0f
            if (done < 0.8f) preempt("new video first") { it.kind == Kind.VIDEO && !it.fresh }
        }
        wakeLanes()
    }

    private fun conditionsChanged() {
        val s = prefs.settings.value
        preempt("unplugged") { conditions.hold(it.kind, it.fresh, s) == Hold.CHARGER }
        wakeLanes()
    }

    private fun wakeLanes() = wake.values.forEach { it.trySend(Unit) }

    private fun preempt(why: String, which: (Item) -> Boolean) {
        running.values.filter { which(it.first) }.forEach { it.second.cancel(CancellationException(why)) }
    }

    // ---- Doing it

    private sealed interface Pick {
        data class Go(val item: Item) : Pick
        data class Held(val hold: Hold) : Pick
        /** Something is there but may still be written to. */
        data object Soon : Pick
        data object Idle : Pick
    }

    private suspend fun lane(kind: Kind) {
        while (true) {
            val pick = pick(kind)
            state.update { live ->
                live.copy(holds = if (pick is Pick.Held) live.holds + (kind to pick.hold) else live.holds - kind)
            }
            when (pick) {
                is Pick.Go -> run(pick.item)
                is Pick.Held -> {
                    if (kind == Kind.VIDEO && pick.hold != Hold.CAMERA) unhideAll()
                    withTimeoutOrNull(30_000) { wake.getValue(kind).receive() }
                }
                Pick.Soon -> withTimeoutOrNull(2_000) { wake.getValue(kind).receive() }
                Pick.Idle -> wake.getValue(kind).receive()
            }
        }
    }

    private suspend fun pick(kind: Kind): Pick {
        val s = prefs.settings.value
        if (!Access.files(context)) return Pick.Held(Hold.PERMISSION)
        for (fresh in listOf(true, false)) {
            if (!(if (fresh) s.squeezeNew else s.squeezeOld)) continue
            val now = System.currentTimeMillis()
            if (dao.waiting(kind, fresh, now) == 0) continue
            conditions.hold(kind, fresh, s)?.let { return Pick.Held(it) }
            dao.next(kind, fresh, now, quietSince = now - quiet(kind), future = now + 60_000)?.let { return Pick.Go(it) }
            return Pick.Soon
        }
        return Pick.Idle
    }

    private suspend fun run(item: Item) {
        val job = scope.launch(Dispatchers.IO) {
            val lock = context.getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "assara:squeeze")
            lock.acquire(3 * 60 * 60_000L)
            try {
                squeeze(item)
            } finally {
                lock.release()
            }
        }
        running[item.kind] = item to job
        show(item, 0f)
        try {
            job.join()
        } finally {
            running.remove(item.kind)
            state.update { it.copy(active = it.active - item.kind) }
        }
    }

    private fun show(item: Item, progress: Float) = state.update {
        val active = Active(File(item.path).name, item.kind, item.fresh, item.originalBytes, progress)
        it.copy(active = it.active + (item.kind to active))
    }

    private suspend fun squeeze(queued: Item) {
        // The row may have been hidden, moved or dropped since it was picked.
        val row = dao.get(queued.path)?.takeIf { it.state == State.WAITING } ?: return
        val original = File(row.path)
        var source = row.hiddenPath?.let(::File) ?: original
        if (!source.exists()) return dao.remove(row.path)
        var item = row.copy(bytes = source.length(), originalBytes = source.length(), tries = row.tries + 1)

        val touched = source.lastModified()
        val now = System.currentTimeMillis()
        if (now - touched in 0 until quiet(item.kind)) return dao.put(row.copy(modifiedMs = touched))
        // Something about this file keeps bringing the whole app down.
        if (item.tries > MAX_STARTS) return settle(item, State.FAILED, Fail.ENCODER.name)
        if (item.kind == Kind.VIDEO && item.fresh && prefs.settings.value.hideUntilDone && item.hiddenPath == null) {
            hide(item)?.let {
                item = it
                source = File(it.hiddenPath!!)
            }
        }
        dao.put(item)

        val temp = SafeSwap.tempFor(original, if (item.kind == Kind.VIDEO) "mp4" else "jpg")
        try {
            temp.delete()
            when (item.kind) {
                Kind.VIDEO -> video(item, original, source, temp)
                Kind.PHOTO -> photo(item, original, source, temp)
            }
        } catch (e: CancellationException) {
            // Making room for something else is not the file's fault.
            withContext(NonCancellable) {
                dao.get(item.path)?.takeIf { it.state == State.WAITING }?.let { dao.put(it.copy(tries = row.tries)) }
            }
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Failed on ${original.name}", e)
            fail(item, Fail.ENCODER)
        } finally {
            temp.delete()
        }
    }

    private suspend fun video(item: Item, original: File, source: File, temp: File) {
        val s = prefs.settings.value
        val probe = videos.probe(source) ?: return fail(item, Fail.UNREADABLE)
        val plan = when (val p = Planner.video(probe.facts, s.quality)) {
            is VideoPlan.Leave -> return leave(item, p.why)
            is VideoPlan.Encode -> p
        }
        roomFor(plan.estimatedBytes, temp)?.let { return fail(item, it) }

        var problem = Fail.ENCODER
        // Some phones have a poor HEVC encoder. H.264 is larger but works everywhere.
        for (hevc in if (VideoSqueezer.hasHevcEncoder) listOf(true, false) else listOf(false)) {
            try {
                videos.encode(source, temp, probe, plan, hevc) { show(item, it) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Encoding ${original.name} failed, hevc=$hevc", e)
                problem = Fail.ENCODER
                continue
            }
            if (!Planner.worthKeeping(source.length(), temp.length())) {
                problem = Fail.BIGGER
                continue
            }
            if (!videos.verify(source, probe, temp)) {
                problem = Fail.LOOKS_WRONG
                continue
            }
            return finish(item, original, source, temp)
        }
        fail(item, problem)
    }

    private suspend fun photo(item: Item, original: File, source: File, temp: File) {
        val s = prefs.settings.value
        val facts = photos.probe(source) ?: return fail(item, Fail.UNREADABLE)
        val plan = when (val p = Planner.photo(facts, s.quality)) {
            is PhotoPlan.Leave -> return leave(item, p.why)
            is PhotoPlan.Encode -> p
        }
        when (val marker = PhotoMarkers.find(source)) {
            null -> Unit
            Skip.MOTION_PHOTO -> if (!s.motionPhotos) return leave(item, marker)
            else -> return leave(item, marker)
        }
        roomFor(plan.estimatedBytes, temp)?.let { return fail(item, it) }
        when (photos.encode(source, temp, facts, plan, s.quality.jpegQuality)) {
            PhotoSqueezer.Result.Transparent -> return leave(item, Skip.TRANSPARENT)
            PhotoSqueezer.Result.Unreadable -> return fail(item, Fail.UNREADABLE)
            PhotoSqueezer.Result.LooksWrong -> return fail(item, Fail.LOOKS_WRONG)
            PhotoSqueezer.Result.Ok -> Unit
        }
        if (!Planner.worthKeeping(source.length(), temp.length())) return leave(item, Skip.LIGHT)
        finish(item, original, source, temp)
    }

    private fun roomFor(estimated: Long, temp: File): Fail? {
        val folder = temp.parentFile ?: return Fail.NOT_WRITABLE
        if (folder.usableSpace < estimated * 3 / 2 + 50_000_000) return Fail.NO_SPACE
        return try {
            temp.createNewFile()
            null
        } catch (_: IOException) {
            Fail.NOT_WRITABLE
        }
    }

    /** From here on nothing may interrupt: the small copy is good and takes the original's place. */
    private suspend fun finish(item: Item, original: File, source: File, temp: File) = withContext(NonCancellable) {
        val before = source.length()
        if (before != item.bytes) {
            // Edited, deleted or moved while we were busy with it. Our copy is out of date, so drop it.
            if (source.exists()) dao.put(item.copy(bytes = before, originalBytes = before, modifiedMs = source.lastModified(), tries = 0))
            return@withContext
        }
        val favourite = isFavourite(original)
        val target = SafeSwap.replace(original, source, temp)
        dao.move(
            item.path,
            item.copy(
                path = target.path, bytes = target.length(), originalBytes = before,
                state = State.DONE, reason = null, hiddenPath = null, finishedAt = System.currentTimeMillis(),
            ),
        )
        val uri = rescan(setOf(original.path, target.path))[target.path]
        if (favourite && uri != null) markFavourite(uri)
    }

    private suspend fun leave(item: Item, why: Skip) = settle(item, State.SKIPPED, why.name)

    /**
     * Phones restart their media service now and then, or hand its encoder to another app, and any
     * file open at that moment fails. So most failures get two more chances, a while apart.
     */
    private suspend fun fail(item: Item, why: Fail) {
        val lasting = why == Fail.NO_SPACE || why == Fail.NOT_WRITABLE || why == Fail.BIGGER
        if (lasting || item.tries >= MAX_TRIES) return settle(item, State.FAILED, why.name)
        val pause = if (item.tries == 1) 60_000L else 10 * 60_000L
        settle(item.copy(retryAt = System.currentTimeMillis() + pause), State.WAITING, why.name)
        scope.launch {
            delay(pause + 500)
            wakeLanes()
        }
    }

    /** The original stays. If it was hidden, it comes back. */
    private suspend fun settle(item: Item, state: State, reason: String) = withContext(NonCancellable) {
        val back = item.hiddenPath?.let { putBack(File(it)) } ?: File(item.path)
        dao.move(
            item.path,
            item.copy(
                path = back.path, state = state, reason = reason, hiddenPath = null,
                bytes = back.length(), finishedAt = if (state == State.WAITING) 0 else System.currentTimeMillis(),
            ),
        )
    }

    // ---- Keeping new videos out of other apps' sight until they are small

    /** @return false when hiding is switched off or not possible right now */
    private suspend fun hideNew(): Boolean {
        val s = prefs.settings.value
        if (!s.hideUntilDone || !s.squeezeNew) return false
        val hold = conditions.hold(Kind.VIDEO, fresh = true, s)
        if (hold != null && hold != Hold.CAMERA) return false
        for (item in dao.freshVisibleVideos(System.currentTimeMillis(), quietSince = System.currentTimeMillis() - 2_000)) {
            val original = File(item.path)
            if (running[Kind.VIDEO]?.first?.path == item.path) continue
            if (System.currentTimeMillis() - original.lastModified() < 2_000) continue
            hide(item)
        }
        return true
    }

    /** @return the item with its hidden place, or null if it had to stay visible */
    private suspend fun hide(item: Item): Item? = withContext(NonCancellable) {
        try {
            val hidden = item.copy(hiddenPath = SafeSwap.hide(File(item.path)).path)
            dao.put(hidden)
            rescan(setOf(item.path))
            hidden
        } catch (e: IOException) {
            Log.w(TAG, "Could not hide ${item.path}", e)
            null
        }
    }

    private suspend fun unhideAll() {
        for (item in dao.hidden()) {
            if (running[item.kind]?.first?.path == item.path) continue
            val hidden = File(item.hiddenPath ?: continue)
            val back = if (hidden.exists()) putBack(hidden) else File(item.path)
            dao.move(item.path, item.copy(path = back.path, hiddenPath = null))
        }
    }

    private suspend fun putBack(hidden: File): File {
        val back = SafeSwap.unhide(hidden)
        rescan(setOf(back.path))
        return back
    }

    /** Cleans up after a crash, a flat battery or a reinstall. Does not need the database. */
    private suspend fun recover() {
        if (!Access.files(context)) return
        val folders = buildSet {
            dao.known().mapTo(this) { File(it.path).parentFile }
            @Suppress("DEPRECATION")
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM)
                .listFiles { f -> f.isDirectory }?.let(::addAll)
        }
        for (folder in folders.filterNotNull()) {
            val files = folder.listFiles { _, name ->
                name.startsWith(SafeSwap.TEMP_PREFIX) || name.startsWith(SafeSwap.HIDDEN_PREFIX)
            } ?: continue
            for (file in files) {
                if (file.name.startsWith(SafeSwap.TEMP_PREFIX)) {
                    file.delete()
                } else if (replacementExists(file)) {
                    // The small copy was verified before it got its final name; only this delete was missed.
                    file.delete()
                } else {
                    runCatching { putBack(file) }.onFailure { Log.w(TAG, "Could not restore ${file.name}", it) }
                }
            }
        }
        for (item in dao.hidden()) dao.put(item.copy(hiddenPath = null))
    }

    private fun replacementExists(hidden: File): Boolean {
        val original = SafeSwap.originalOf(hidden)
        val before = videos.probe(hidden) ?: return false
        return listOf(original, File(original.parentFile, original.nameWithoutExtension + ".mp4")).any { file ->
            file.exists() && videos.probe(file)?.let {
                Planner.durationsMatch(before.facts.durationMs, it.facts.durationMs)
            } == true
        }
    }

    // ---- The system's media library

    private suspend fun rescan(paths: Set<String>): Map<String, Uri?> {
        val found = ConcurrentHashMap<String, Uri>()
        val left = CompletableDeferred<Unit>()
        val count = java.util.concurrent.atomic.AtomicInteger(paths.size)
        MediaScannerConnection.scanFile(context, paths.toTypedArray(), null) { path, uri ->
            if (uri != null) found[path] = uri
            if (count.decrementAndGet() == 0) left.complete(Unit)
        }
        withTimeoutOrNull(10_000) { left.await() }
        return found
    }

    private fun isFavourite(file: File): Boolean {
        if (Build.VERSION.SDK_INT < 30) return false
        return runCatching {
            @Suppress("DEPRECATION")
            context.contentResolver.query(
                MediaStore.Files.getContentUri("external"),
                arrayOf(MediaStore.MediaColumns.IS_FAVORITE),
                "${MediaStore.MediaColumns.DATA} = ?", arrayOf(file.path), null,
            )?.use { it.moveToFirst() && it.getInt(0) == 1 } ?: false
        }.getOrDefault(false)
    }

    private fun markFavourite(uri: Uri) {
        if (Build.VERSION.SDK_INT < 30) return
        runCatching {
            context.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_FAVORITE, 1) }, null, null)
        }
    }

    private companion object {
        const val TAG = "Assara"
        const val MAX_TRIES = 3
        const val MAX_STARTS = 5

        /** Some cameras save a quick photo first and overwrite it with the finished one seconds later. */
        fun quiet(kind: Kind) = if (kind == Kind.PHOTO) 10_000L else 3_000L
    }
}
