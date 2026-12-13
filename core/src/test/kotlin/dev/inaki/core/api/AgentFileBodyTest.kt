package dev.inaki.core.api

import kotlin.test.Test
import kotlin.test.assertEquals

class AgentFileBodyTest {
    @Test
    fun `a sent file keeps its caption apart and drops its file line`() {
        val body = AgentFileBody.parse("@audio nota.ogg (audio/ogg) at file:f1\n@caption: Resumen de la reunión")

        assertEquals(AgentFileBody(text = "", caption = "Resumen de la reunión"), body)
    }

    @Test
    fun `a sent file without caption has no caption`() {
        assertEquals(AgentFileBody(text = "", caption = null), AgentFileBody.parse("@photo foto.jpg (image/jpeg) at file:f2"))
    }

    @Test
    fun `an album drops its header and every member line`() {
        val content = "@album (2 items):\n@photo a.jpg (image/jpeg) at file:a\n@photo b.jpg (image/jpeg) at file:b\n@caption: Las dos fotos"

        assertEquals(AgentFileBody(text = "", caption = "Las dos fotos"), AgentFileBody.parse(content))
    }

    @Test
    fun `text around the file block stays as text`() {
        val content = "La sesión anterior se perdió.\n\n@file informe.pdf (application/pdf) at file:f3\n@caption: El informe"

        assertEquals(AgentFileBody(text = "La sesión anterior se perdió.", caption = "El informe"), AgentFileBody.parse(content))
    }

    @Test
    fun `an answer without a file is left as it is`() {
        val text = "hola\n@caption: esto lo escribió el agente"

        assertEquals(AgentFileBody(text = text, caption = null), AgentFileBody.parse(text))
    }
}
