package dev.inaki.app.ui.chat

import androidx.annotation.StringRes
import dev.inaki.app.R

/** A slash command the server answers without the agent (gateway-slash-commands S6). */
data class SlashCommand(val name: String, @StringRes val description: Int)

object SlashCommands {
    /** The operator role exactly as `GET /v1/me` sends it (`usuario.rol`). */
    const val OPERATOR = "operator"

    private val READ = listOf(
        SlashCommand("/model", R.string.slash_model),
        SlashCommand("/effort", R.string.slash_effort),
        SlashCommand("/temperature", R.string.slash_temperature),
    )
    private val HELP = SlashCommand("/help", R.string.slash_help)
    private val OPERATOR_ONLY = listOf(
        SlashCommand("/scheduler", R.string.slash_scheduler),
        SlashCommand("/backup", R.string.slash_backup),
        SlashCommand("/reload", R.string.slash_reload),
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
