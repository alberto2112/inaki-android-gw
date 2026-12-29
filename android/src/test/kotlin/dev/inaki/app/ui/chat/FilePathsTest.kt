package dev.inaki.app.ui.chat

import dev.inaki.core.api.Attachment
import kotlin.test.Test
import kotlin.test.assertEquals

class FilePathsTest {
    private fun file(id: String, name: String) = Attachment(id, name, "application/vnd.inaki.artifact+zip", 10)

    private fun agent(key: String, files: List<Attachment> = emptyList(), paths: Map<String, String> = emptyMap()) =
        ChatBubble(key, ChatRole.AGENT, "", files, filePaths = paths)

    @Test
    fun `a path echoed in a later answer goes to the newest file of that name before it`() {
        val messages = listOf(
            agent("a", listOf(file("v1", "lista.iart"))),
            agent("b", paths = mapOf("lista.iart" to "/srv/v1.iart")),
            agent("c", listOf(file("v2", "lista.iart"))),
            agent("d", paths = mapOf("lista.iart" to "/srv/v2.iart")),
        )

        assertEquals(mapOf("v1" to "/srv/v1.iart", "v2" to "/srv/v2.iart"), filePaths(messages))
    }

    @Test
    fun `a path in the file's own message goes to that file`() {
        val messages = listOf(agent("a", listOf(file("f1", "menu.pdf")), mapOf("menu.pdf" to "/srv/menu.pdf")))

        assertEquals(mapOf("f1" to "/srv/menu.pdf"), filePaths(messages))
    }

    @Test
    fun `a path with no file of that name before it is dropped`() {
        assertEquals(emptyMap<String, String>(), filePaths(listOf(agent("a", paths = mapOf("x.pdf" to "/srv/x.pdf")))))
    }
}
