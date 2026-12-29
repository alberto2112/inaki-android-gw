package dev.inaki.app.ui

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideOutHorizontally
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hasRoute

/*
 * Going back from a conversation slides it to the right while it fades, over the still screen below.
 * The Back button and the Back gesture have separate transitions in NavHost, so both are covered.
 * NavHost takes the gesture's only for the whole app: every other screen keeps the library defaults,
 * repeated here because the library does not expose them.
 */

private const val CHAT_EXIT_MILLIS = 300
private const val DEFAULT_FADE_MILLIS = 700

private typealias NavScope = AnimatedContentTransitionScope<NavBackStackEntry>

private val NavScope.leavesChat: Boolean
    get() = initialState.destination.let { it.hasRoute<ChatRoute>() || it.hasRoute<EphemeralRoute>() }

private fun chatExit(): ExitTransition =
    slideOutHorizontally(tween(CHAT_EXIT_MILLIS)) { width -> width } + fadeOut(tween(CHAT_EXIT_MILLIS))

internal fun NavScope.popEnter(): EnterTransition =
    if (leavesChat) EnterTransition.None else fadeIn(tween(DEFAULT_FADE_MILLIS))

internal fun NavScope.popExit(): ExitTransition =
    if (leavesChat) chatExit() else fadeOut(tween(DEFAULT_FADE_MILLIS))

internal fun NavScope.gesturePopEnter(): EnterTransition =
    if (leavesChat) EnterTransition.None else fadeIn(spring(dampingRatio = 1f, stiffness = 1600f))

internal fun NavScope.gesturePopExit(): ExitTransition =
    if (leavesChat) chatExit() else scaleOut(targetScale = 0.7f)
