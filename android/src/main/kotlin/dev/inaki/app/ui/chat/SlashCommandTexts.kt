package dev.inaki.app.ui.chat

import androidx.annotation.StringRes
import dev.inaki.app.R

/** What the command does, in the list of suggestions; null for one this app has no text for. */
@get:StringRes
val SlashCommand.description: Int?
    get() = when (name) {
        "/model" -> R.string.slash_model
        "/effort" -> R.string.slash_effort
        "/temperature" -> R.string.slash_temperature
        "/help" -> R.string.slash_help
        "/scheduler" -> R.string.slash_scheduler
        "/backup" -> R.string.slash_backup
        "/reload" -> R.string.slash_reload
        else -> null
    }
