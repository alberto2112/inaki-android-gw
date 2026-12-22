package dev.inaki.app.ui

import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController

/**
 * Goes back from the screen of [entry], once. A screen can still be pressed while it fades out, so
 * a second Back from it would pop the screen below, down to an empty stack: a blank app. It only
 * pops while [entry] is the current screen and there is one to go back to.
 *
 * The lifecycle of [entry] is not asked: it is not resumed while the screen fades in or the app is
 * in the background, and going back (or closing a form once it is saved) must work then too.
 */
internal fun NavController.leave(entry: NavBackStackEntry) {
    if (currentBackStackEntry?.id == entry.id && previousBackStackEntry != null) popBackStack()
}
