package dev.inaki.app.ui.chat

/** A slash command the server answers without the agent (gateway-slash-commands S6). */
data class SlashCommand(val name: String)

object SlashCommands {
    /** The operator role exactly as `GET /v1/me` sends it (`usuario.rol`). */
    const val OPERATOR = "operator"

    private val READ = listOf(
        SlashCommand("/model"),
        SlashCommand("/effort"),
        SlashCommand("/temperature"),
    )
    private val HELP = SlashCommand("/help")
    private val OPERATOR_ONLY = listOf(
        SlashCommand("/scheduler"),
        SlashCommand("/backup"),
        SlashCommand("/reload"),
    )

    /** What the user's role (`GET /v1/me`) may run; none while the role is unknown. */
    fun forRole(role: String?): List<SlashCommand> = when (role) {
        null -> emptyList()
        OPERATOR -> READ + OPERATOR_ONLY + HELP
        else -> READ + HELP
    }

    /** The commands to offer while the draft is a slash still being typed: `/`, `/mo`… never once it has an argument. */
    fun suggestions(draft: String, commands: List<SlashCommand>): List<SlashCommand> {
        if (!draft.startsWith("/") || draft.any(Char::isWhitespace)) return emptyList()
        val typed = draft.lowercase()
        return commands.filter { it.name.startsWith(typed) && it.name != typed }
    }
}
