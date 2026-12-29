package dev.inaki.app.ui.artifact

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** artifacts-iart: the inline height, when a drag goes on to the chat, and which folders the viewer opens. */
class ArtifactRulesTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `inline it takes 2 thirds of the chat's visible area`() {
        assertEquals(600.dp, artifactInlineHeight(viewport = 900.dp, screenHeight = 2_000.dp))
    }

    @Test
    fun `before the chat's area is known it takes half the screen`() {
        assertEquals(400.dp, artifactInlineHeight(viewport = Dp.Unspecified, screenHeight = 800.dp))
        assertEquals(400.dp, artifactInlineHeight(viewport = 0.dp, screenHeight = 800.dp))
    }

    @Test
    fun `a drag the page can still follow stays on the page`() {
        assertEquals(0f, chainedDelta(dx = 0f, dy = -30f) { true })
        assertEquals(0f, chainedDelta(dx = 0f, dy = 30f) { true })
    }

    @Test
    fun `at the page's end, a finger moving up goes on to scroll the chat`() {
        val asked = mutableListOf<Int>()
        assertEquals(-30f, chainedDelta(dx = 2f, dy = -30f) { asked += it; false })
        assertEquals(listOf(1), asked)
    }

    @Test
    fun `at the page's top, a finger moving down goes on to scroll the chat`() {
        val asked = mutableListOf<Int>()
        assertEquals(30f, chainedDelta(dx = 0f, dy = 30f) { asked += it; it == 1 })
        assertEquals(listOf(-1), asked)
    }

    @Test
    fun `a sideways drag or no vertical move is the page's alone`() {
        assertEquals(0f, chainedDelta(dx = 40f, dy = 10f) { false })
        assertEquals(0f, chainedDelta(dx = 0f, dy = 0f) { false })
    }

    @Test
    fun `the viewer opens only an unpacked folder of the artifacts cache`() {
        val store = tmp.newFolder("artifacts")
        val good = File(store, "abc").apply { mkdirs(); File(this, "index.html").writeText("<p>") }
        val empty = File(store, "def").apply { mkdirs() }
        val outside = tmp.newFolder("elsewhere").apply { File(this, "index.html").writeText("<p>") }

        assertTrue(isArtifactFolder(store, good))
        assertFalse(isArtifactFolder(store, empty))
        assertFalse(isArtifactFolder(store, outside))
        assertFalse(isArtifactFolder(store, File(store, "abc/../../elsewhere")))
        assertFalse(isArtifactFolder(store, store))
    }
}
