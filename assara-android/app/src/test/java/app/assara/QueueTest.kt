package app.assara

import androidx.test.core.app.ApplicationProvider
import app.assara.data.Item
import app.assara.data.Kind
import app.assara.data.State
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** The phone's media library is always a little behind. The queue must not believe it over the files. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class QueueTest {
    @get:Rule val folder = TemporaryFolder()

    private val app get() = ApplicationProvider.getApplicationContext<AssaraApp>()
    private val dao get() = app.items

    @After fun closeDatabase() = app.db.close()

    private fun item(name: String, bytes: Long, state: State = State.WAITING, reason: String? = null, hidden: String? = null) = Item(
        path = File(folder.root, name).path, kind = Kind.VIDEO, folder = folder.root.path,
        bytes = bytes, originalBytes = bytes, estimatedBytes = bytes, modifiedMs = 1, fresh = true,
        state = state, reason = reason, hiddenPath = hidden, finishedAt = if (state == State.WAITING) 0 else 1,
    )

    @Test fun `what the user chose by hand survives a change of quality`() = runBlocking {
        dao.put(listOf(item("chosen", 9, State.SKIPPED, "CHOSEN"), item("light", 9, State.SKIPPED, "LIGHT"), item("none", 9)))
        dao.forgetUndone()
        assertEquals(listOf("chosen"), dao.known().map { File(it.path).name })
    }

    @Test fun `a late report does not queue a restored original again`() = runBlocking {
        File(folder.root, "a.mp4").writeText("the original, full size")
        val bytes = File(folder.root, "a.mp4").length()
        dao.put(item("a.mp4", bytes, State.SKIPPED, "CHOSEN"))
        dao.learn(listOf(item("a.mp4", 5))) // the size of the small copy it replaced
        assertEquals("CHOSEN", dao.get(item("a.mp4", 0).path)!!.reason)
    }

    @Test fun `a file that really changed is looked at again`() = runBlocking {
        File(folder.root, "b.mp4").writeText("edited")
        dao.put(item("b.mp4", 99, State.DONE))
        dao.learn(listOf(item("b.mp4", 6)))
        assertEquals(State.WAITING, dao.get(item("b.mp4", 0).path)!!.state)
    }

    @Test fun `a file hidden while the library was being read keeps its row`() = runBlocking {
        val hidden = item("c.mp4", 7, hidden = "/x/.assara-orig-c.mp4")
        dao.put(hidden)
        dao.learn(listOf(item("c.mp4", 8)))
        dao.removeGone(hidden.path)
        assertEquals(hidden, dao.get(hidden.path))

        dao.put(item("d.mp4", 7))
        dao.removeGone(item("d.mp4", 7).path)
        assertNull(dao.get(item("d.mp4", 7).path))
    }
}
