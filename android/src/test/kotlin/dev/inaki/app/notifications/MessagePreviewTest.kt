package dev.inaki.app.notifications

import dev.inaki.core.api.Attachment
import dev.inaki.core.api.Message
import kotlin.test.Test
import kotlin.test.assertEquals

class MessagePreviewTest {
    private val label: (AttachmentKind) -> String = {
        when (it) {
            AttachmentKind.AUDIO -> "audio"
            AttachmentKind.PHOTO -> "foto"
            AttachmentKind.VIDEO -> "vídeo"
            AttachmentKind.DOCUMENT -> "documento"
            AttachmentKind.ARTIFACT -> "artefacto"
        }
    }

    private fun preview(role: String, content: String, vararg files: Attachment) =
        messagePreview(Message(1, role, content, null, attachments = files.toList()), label)

    private val voice = Attachment("a1", "voice.m4a", "audio/mp4", 10)
    private val photo = Attachment("p1", "foto.jpg", "image/jpeg", 10)

    @Test
    fun `a voice note without transcription is just its kind`() {
        assertEquals("(audio)", preview("user", "@audio voice.m4a (audio/mp4) at file:a1", voice))
    }

    @Test
    fun `a voice note with transcription shows what it said`() {
        val content = "@audio voice.m4a (audio/mp4) at file:a1\n@transcription: lo he encontrado en el cajón"

        assertEquals("(audio) lo he encontrado en el cajón", preview("user", content, voice))
    }

    @Test
    fun `a photo shows its caption, or only its kind`() {
        assertEquals("(foto)", preview("assistant", "@photo foto.jpg (image/jpeg) at file:p1", photo))
        assertEquals("(foto) Mira qué atardecer", preview("assistant", "@photo foto.jpg (image/jpeg) at file:p1\n@caption: Mira qué atardecer", photo))
    }

    @Test
    fun `a document, a video and an artifact are told apart`() {
        assertEquals("(documento) menu.pdf", preview("assistant", "", Attachment("d1", "menu.pdf", "application/pdf", 10)))
        assertEquals("(vídeo)", preview("assistant", "", Attachment("v1", "clip.mp4", "video/mp4", 10)))
        assertEquals("(artefacto) tareas.iart", preview("assistant", "", Attachment("t1", "tareas.iart", "application/vnd.inaki.artifact+zip", 10)))
    }

    @Test
    fun `an answer with its own words and a file shows the words after the kind`() {
        val content = "@file tareas.iart (application/vnd.inaki.artifact+zip) at /srv/t.iart\n@caption: Lista al día\n\nTe paso la lista."

        assertEquals("(artefacto) Te paso la lista.", preview("assistant", content))
    }

    @Test
    fun `a message without files is flattened as before`() {
        assertEquals("Hola mundo", preview("assistant", "**Hola**\n\nmundo"))
    }
}
