package dev.inaki.core.api

import kotlin.test.Test
import kotlin.test.assertEquals

class MessageBodyTest {
    /** S11, CA-9: a voice note shows as audio with its transcription under it. */
    @Test
    fun `a voice note keeps its transcription and its caption`() {
        val body = MessageBody.parse(
            "@audio voz.m4a (audio/mp4) at file:f1\n@transcription: busca casas rurales\n@caption: en Asturias",
        )

        assertEquals(MessageBody("en Asturias", voice = true, transcription = "busca casas rurales"), body)
    }

    /** S11: a note that could not be transcribed is still a voice note, with no transcription. */
    @Test
    fun `a voice note without transcription is still a voice note`() {
        assertEquals(MessageBody("", voice = true), MessageBody.parse("@audio voz.m4a (audio/mp4) at file:f1"))
    }

    /** Attachments already show as chips: their line is not repeated as text. */
    @Test
    fun `a file line is not shown as text`() {
        assertEquals(
            MessageBody("mirá esto"),
            MessageBody.parse("@image foto.jpg (image/jpeg) at file:f2\n@caption: mirá esto"),
        )
    }

    /** What the person wrote is shown as written, even when it looks like a marker. */
    @Test
    fun `plain text is left as it is`() {
        val text = "hola\n@caption: esto lo escribí yo"

        assertEquals(MessageBody(text), MessageBody.parse(text))
    }
}
