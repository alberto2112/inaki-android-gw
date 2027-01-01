package dev.inaki.desktop.tools

import dev.inaki.app.devicetools.PendingConfirmation
import dev.inaki.core.devicetools.ScreenConfirmationRequest
import dev.inaki.desktop.notices.Notices
import dev.inaki.desktop.resources.Res
import dev.inaki.desktop.resources.ask_requested_by
import dev.inaki.desktop.resources.command_ask_notice
import dev.inaki.desktop.resources.command_ask_title
import dev.inaki.desktop.resources.screenshot_ask_title
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import org.jetbrains.compose.resources.getString

/**
 * While nobody looks at the window, a notice for each question in it. It does not say the command,
 * which others may see on the screen, and only brings the window back: it is answered there.
 */
internal suspend fun noticesOfQuestions(asking: StateFlow<List<PendingConfirmation>>, inSight: StateFlow<Boolean>, notices: Notices) {
    var shown = emptyMap<Long, PendingConfirmation>()
    combine(asking, inSight) { all, seen -> if (seen) emptyMap() else all.associateBy { it.id } }.distinctUntilChanged().collect { wanted ->
        (shown.keys - wanted.keys).forEach(notices::withdraw)
        (wanted - shown.keys).forEach { (id, question) ->
            val title = if (question.request is ScreenConfirmationRequest) Res.string.screenshot_ask_title else Res.string.command_ask_title
            val by = question.request.requestedBy?.let { getString(Res.string.ask_requested_by, it.name) + ". " }.orEmpty()
            notices.ask(id, getString(title, question.request.agent?.name.orEmpty()), by + getString(Res.string.command_ask_notice))
        }
        shown = wanted
    }
}
