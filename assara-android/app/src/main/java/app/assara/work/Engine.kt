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
import android.webkit.MimeTypeMap
import app.assara.core.PhotoMarkers
import app.assara.core.PhotoPlan
import app.assara.core.Planner
import app.assara.core.SafeSwap
import app.assara.core.Skip
import app.assara.core.VideoPlan
import app.assara.data.Fail
import app.assara.data.Item
import app.assara.data.ItemDao
import app.assara.data.Kept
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
import kotlinx.coroutines.CoroutineStart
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
    /** Held while a file changes its name and its row follows, so nobody sees one without the other. */
    private val moving = Mutex()
    private val libraryChanged = Channel<Unit>(Channel.CONFLATED)
    private val running = ConcurrentHashMap<Kind, Pair<Item, Job>>()
    /** Files the user has just asked to keep as they are. Nothing else may touch them meanwhile. */
    private val chosen: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val notes = KeepNotes(context)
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
            moving.withLock { recover() }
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
        scope.launch {
            sync(full = true)
            if (loops?.isActive == true) moving.withLock { tidy(starting = false) }
        }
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
                dropExpired(began)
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
                is Pick.Held -> withTimeoutOrNull(30_000) { wake.getValue(kind).receive() }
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
        // Started only once it is on record, so that nothing moves the file from under it.
        val job = scope.launch(Dispatchers.IO, CoroutineStart.LAZY) {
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
        if (queued.path in chosen) return delay(300)
        val item = moving.withLock { claim(queued.path) } ?: return
        // Something about this file keeps bringing the whole app down.
        if (item.tries > MAX_STARTS) return settle(item, State.FAILED, Fail.ENCODER.name)
        val original = File(item.path)
        val source = item.hiddenPath?.let(::File) ?: original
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
                moving.withLock {
                    dao.get(item.path)?.takeIf { it.state == State.WAITING }?.let { dao.put(it.copy(tries = item.tries - 1)) }
                }
            }
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Failed on ${original.name}", e)
            fail(item, Fail.ENCODER)
        } finally {
            temp.delete()
        }
    }

    /** The file as it is now, hidden if it should be, or null when it is not ready or no longer there. */
    private suspend fun claim(path: String): Item? {
        // It may have been hidden, moved or dropped since it was picked.
        val row = dao.get(path)?.takeIf { it.state == State.WAITING } ?: return null
        val source = File(row.hiddenPath ?: row.path)
        if (!source.exists()) {
            dao.remove(row.path)
            return null
        }
        val touched = source.lastModified()
        if (System.currentTimeMillis() - touched in 0 until quiet(row.kind)) {
            dao.put(row.copy(modifiedMs = touched))
            return null
        }
        val item = row.copy(bytes = source.length(), originalBytes = source.length(), tries = row.tries + 1)
        dao.put(item)
        val hides = item.kind == Kind.VIDEO && item.fresh && item.hiddenPath == null && prefs.settings.value.hideUntilDone
        return if (hides) hide(item) ?: item else item
    }

    private suspend fun video(item: Item, original: File, source: File, temp: File) {
        val s = prefs.settings.value
        val probe = videos.probe(source) ?: return fail(item, Fail.UNREADABLE)
        val plan = when (val p = Planner.video(probe.facts, s.quality)) {
            is VideoPlan.Leave -> return leave(item, p.why)
            is VideoPlan.Encode -> p
        }
        roomFor(plan.estimatedBytes, temp)?.let { return fail(item, it) }
        if (item.fresh) notes.waiting(item, source)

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
        val (target, favourite) = moving.withLock { swap(item, original, source, temp) } ?: return@withContext
        val uri = rescan(setOf(original.path, target.path))[target.path]
        if (favourite && uri != null) markFavourite(uri)
    }

    /** @return the small file in its final place and whether it was a favourite, or null if nothing was replaced */
    private suspend fun swap(item: Item, original: File, source: File, temp: File): Pair<File, Boolean>? {
        // The user may have asked for the original at the very last moment.
        if (original.path in chosen || dao.get(item.path)?.state != State.WAITING) return null
        val before = source.length()
        if (before != item.bytes) {
            // Edited, deleted or moved while we were busy with it. Our copy is out of date, so drop it.
            if (source.exists()) dao.put(item.copy(bytes = before, originalBytes = before, modifiedMs = source.lastModified(), tries = 0))
            return null
        }
        val favourite = isFavourite(original)
        val days = prefs.settings.value.keepDays
        val swapped = SafeSwap.replace(original, source, temp, keep = days > 0)
        val target = swapped.file
        val now = System.currentTimeMillis()
        val done = item.copy(
            path = target.path, bytes = target.length(), originalBytes = before,
            state = State.DONE, reason = null, hiddenPath = null, finishedAt = now,
        )
        val kept = swapped.kept?.let {
            Kept(
                path = it.path, originalPath = original.path, originalBytes = before,
                smallPath = target.path, smallBytes = done.bytes, kind = item.kind,
                savedAt = now, until = now + days * DAY,
            )
        }
        dao.swapped(item.path, done, kept)
        if (item.kind == Kind.VIDEO && item.fresh) {
            if (kept != null) notes.kept(kept, days) else notes.cancel(original.path)
        }
        return target to favourite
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
        if (item.kind == Kind.VIDEO && item.fresh) notes.cancel(item.path)
        moving.withLock {
            val back = item.hiddenPath?.let { putBack(File(it)) } ?: File(item.path)
            dao.move(
                item.path,
                item.copy(
                    path = back.path, state = state, reason = reason, hiddenPath = null,
                    bytes = back.length(), finishedAt = if (state == State.WAITING) 0 else System.currentTimeMillis(),
                ),
            )
        }
    }

    // ---- Full quality for the ones that matter

    /** The user wants this file as it was shot, whether it is waiting, half done or already small. */
    fun keepOriginal(originalPath: String): Job = scope.launch(Dispatchers.IO) {
        chosen += originalPath
        notes.cancel(originalPath)
        try {
            running.values.filter { it.first.path == originalPath }.forEach { it.second.cancelAndJoin() }
            val row = dao.get(originalPath)
            if (row?.state == State.WAITING) settle(row, State.SKIPPED, Skip.CHOSEN.name)
            else dao.keptOf(originalPath)?.let { restore(it) }
        } catch (e: IOException) {
            Log.w(TAG, "Could not bring back $originalPath", e)
        } finally {
            chosen -= originalPath
            notes.cancel(originalPath)
        }
    }

    private suspend fun restore(kept: Kept) = withContext(NonCancellable) {
        val small = File(kept.smallPath)
        val back = moving.withLock {
            val file = File(kept.path)
            if (!file.exists()) return@withContext dao.dropKept(kept.path)
            // A small copy that was edited since is the user's own work and stays.
            val untouched = small.length() == kept.smallBytes
            val favourite = untouched && isFavourite(small)
            val back = SafeSwap.restore(file, File(kept.originalPath), small.takeIf { untouched })
            dao.restored(
                kept,
                Item(
                    path = back.path, kind = kept.kind, folder = back.parent.orEmpty(),
                    bytes = kept.originalBytes, originalBytes = kept.originalBytes, estimatedBytes = kept.originalBytes,
                    modifiedMs = back.lastModified(), fresh = true,
                    state = State.SKIPPED, reason = Skip.CHOSEN.name, finishedAt = System.currentTimeMillis(),
                ),
                smallGone = untouched || !small.exists(),
            )
            back to favourite
        }
        val uri = rescan(setOf(small.path, back.first.path))[back.first.path]
        if (back.second && uri != null) markFavourite(uri)
    }

    private suspend fun dropExpired(now: Long) {
        for (kept in dao.keptUntil(now)) moving.withLock { drop(kept) }
    }

    /** Frees the space now instead of waiting for each one's day. */
    fun dropAllKept() {
        scope.launch(Dispatchers.IO) {
            dropExpired(Long.MAX_VALUE)
            sync(full = true) // files that did not fit before may fit now
        }
    }

    private suspend fun drop(kept: Kept) {
        val file = File(kept.path)
        if (file.exists() && !file.delete()) return
        dao.dropKept(kept.path)
        notes.cancel(kept.originalPath)
    }

    // ---- Keeping new videos out of other apps' sight until they are small

    /**
     * Also while the work has to wait for a cooler phone or a fuller battery: the point is that no
     * other app uploads the large file first. The notification says where the video went.
     *
     * @return false when hiding is switched off
     */
    private suspend fun hideNew(): Boolean {
        val s = prefs.settings.value
        if (!s.hideUntilDone || !s.squeezeNew) return false
        for (seen in dao.freshVisibleVideos(System.currentTimeMillis(), quietSince = System.currentTimeMillis() - 2_000)) {
            val hidden = moving.withLock {
                val item = dao.get(seen.path)?.takeIf { it.state == State.WAITING && it.hiddenPath == null }
                val busy = running[Kind.VIDEO]?.first?.path == seen.path || seen.path in chosen
                if (item == null || busy || System.currentTimeMillis() - File(item.path).lastModified() < 2_000) null
                else hide(item)
            }
            if (hidden != null) notes.waiting(hidden, File(hidden.hiddenPath!!))
        }
        return true
    }

    /** @return the item with its hidden place, or null if it had to stay visible */
    private suspend fun hide(item: Item): Item? = withContext(NonCancellable) {
        try {
            val hidden = item.copy(hiddenPath = SafeSwap.hide(File(item.path)).path)
            dao.put(hidden)
            scope.launch { rescan(setOf(item.path)) }
            hidden
        } catch (e: IOException) {
            Log.w(TAG, "Could not hide ${item.path}", e)
            null
        }
    }

    private suspend fun unhideAll() {
        for (seen in dao.hidden()) moving.withLock {
            val item = dao.get(seen.path) ?: return@withLock
            val hidden = File(item.hiddenPath ?: return@withLock)
            if (running[item.kind]?.first?.path == item.path || item.path in chosen) return@withLock
            val back = if (hidden.exists()) putBack(hidden) else File(item.path)
            dao.move(item.path, item.copy(path = back.path, hiddenPath = null))
            notes.cancel(item.path)
        }
    }

    private fun putBack(hidden: File): File {
        val back = SafeSwap.unhide(hidden)
        scope.launch { rescan(setOf(back.path)) }
        return back
    }

    /** Cleans up after a crash, a flat battery or a reinstall. Does not need the database. */
    private suspend fun recover() {
        if (!Access.files(context)) return
        tidy(starting = true)
        for (item in dao.hidden()) dao.put(item.copy(hiddenPath = null))
    }

    /**
     * Every hidden file must have a row that says why. One without comes back into view.
     *
     * @param starting nothing is being worked on yet, so everything unfinished goes
     */
    private suspend fun tidy(starting: Boolean) {
        val known = dao.keptPaths().toMutableSet()
        if (!starting) dao.hidden().mapNotNullTo(known) { it.hiddenPath }
        val folders = buildSet {
            dao.known().mapTo(this) { File(it.path).parentFile }
            @Suppress("DEPRECATION")
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM)
                .listFiles { f -> f.isDirectory }?.let(::addAll)
        }
        for (folder in folders.filterNotNull()) {
            val files = folder.listFiles { _, name ->
                name.startsWith(SafeSwap.TEMP_PREFIX) || name.startsWith(SafeSwap.HIDDEN_PREFIX) ||
                    name.startsWith(SafeSwap.KEPT_PREFIX)
            } ?: continue
            for (file in files) {
                if (file.path in known) continue
                val small = if (file.name.startsWith(SafeSwap.TEMP_PREFIX)) null else replacementOf(file)
                if (file.name.startsWith(SafeSwap.TEMP_PREFIX)) {
                    if (starting) file.delete()
                } else if (small != null) {
                    // The small copy was verified before it got its final name. The original only has to be written down.
                    runCatching { adopt(file, small) }.onFailure { Log.w(TAG, "Could not set ${file.name} aside", it) }
                } else {
                    runCatching { putBack(file) }.onFailure { Log.w(TAG, "Could not restore ${file.name}", it) }
                }
            }
        }
    }

    private suspend fun adopt(file: File, small: File) {
        val original = SafeSwap.originalOf(file)
        val set = if (file.name.startsWith(SafeSwap.HIDDEN_PREFIX)) SafeSwap.setAside(file) else file
        val now = System.currentTimeMillis()
        dao.put(
            Kept(
                path = set.path, originalPath = original.path, originalBytes = set.length(),
                smallPath = small.path, smallBytes = small.length(),
                kind = if (isVideo(original)) Kind.VIDEO else Kind.PHOTO,
                savedAt = now, until = now + prefs.settings.value.keepDays.coerceAtLeast(1) * DAY,
            ),
        )
    }

    private fun isVideo(file: File) = MimeTypeMap.getSingleton()
        .getMimeTypeFromExtension(file.extension.lowercase())?.startsWith("video/") == true

    /** The small copy that took this file's place, if there is one. */
    private fun replacementOf(aside: File): File? {
        val original = SafeSwap.originalOf(aside)
        val places = listOf("mp4", "jpg").map { File(original.parentFile, "${original.nameWithoutExtension}.$it") }
        val there = (listOf(original) + places).distinct().filter { it.exists() && it.length() < aside.length() }
        if (!isVideo(original)) return there.firstOrNull { !isVideo(it) }
        val before = videos.probe(aside) ?: return null
        return there.firstOrNull { file ->
            isVideo(file) && videos.probe(file)?.let {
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
        const val DAY = 24 * 60 * 60_000L
        const val MAX_TRIES = 3
        const val MAX_STARTS = 5

        /** Some cameras save a quick photo first and overwrite it with the finished one seconds later. */
        fun quiet(kind: Kind) = if (kind == Kind.PHOTO) 10_000L else 3_000L
    }
}
