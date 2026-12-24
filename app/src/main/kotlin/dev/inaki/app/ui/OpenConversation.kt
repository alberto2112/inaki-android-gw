package dev.inaki.app.ui

import androidx.navigation.NavController

/**
 * Opens a conversation ([ChatRoute] or [EphemeralRoute]) right over the sessions, whatever was open
 * before: Back from a conversation always goes to the sessions, never to another conversation.
 */
internal fun NavController.openConversation(route: Any) {
    navigate(route) { popUpTo(SessionsRoute) }
}
