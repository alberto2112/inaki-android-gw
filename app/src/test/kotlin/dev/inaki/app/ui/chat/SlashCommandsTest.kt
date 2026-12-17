package dev.inaki.app.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Test

class SlashCommandsTest {
    private fun names(commands: List<SlashCommand>) = commands.map { it.name }

    @Test
    fun `an operator gets the six commands`() {
        assertEquals(
            listOf("/model", "/effort", "/temperature", "/scheduler", "/reload", "/help"),
            names(SlashCommands.forRole("operador")),
        )
    }

    @Test
    fun `a guest gets the three read commands and help`() {
        assertEquals(listOf("/model", "/effort", "/temperature", "/help"), names(SlashCommands.forRole("invitado")))
    }

    @Test
    fun `an unknown role offers nothing`() {
        assertEquals(emptyList<String>(), names(SlashCommands.forRole(null)))
    }

    @Test
    fun `suggestions follow the slash being typed`() {
        val all = SlashCommands.forRole("operador")
        assertEquals(6, SlashCommands.suggestions("/", all).size)
        assertEquals(listOf("/model"), names(SlashCommands.suggestions("/mo", all)))
        assertEquals(listOf("/reload"), names(SlashCommands.suggestions("/RE", all)))
    }

    @Test
    fun `no suggestions once the command is complete, has arguments, or is not a slash`() {
        val all = SlashCommands.forRole("operador")
        assertEquals(emptyList<String>(), names(SlashCommands.suggestions("/model", all)))
        assertEquals(emptyList<String>(), names(SlashCommands.suggestions("/model gpt", all)))
        assertEquals(emptyList<String>(), names(SlashCommands.suggestions("hola /", all)))
        assertEquals(emptyList<String>(), names(SlashCommands.suggestions("", all)))
    }
}
