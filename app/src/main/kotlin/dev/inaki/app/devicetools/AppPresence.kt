package dev.inaki.app.devicetools

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine

/** Where an SMS confirmation is asked (S9). */
enum class ConfirmationSurface {
    SHEET,
    NOTIFICATION;

    companion object {
        /** In-app sheet only while the person can see and use the app; anywhere else a notification. */
        fun choose(started: Boolean, locked: Boolean) = if (started && !locked) SHEET else NOTIFICATION
    }
}

/** Whether the app is visible: [started] drives the streams, [onScreen] (started and not locked) the confirmation surface. */
class AppPresence(locked: Flow<Boolean>) {
    private val startedState = MutableStateFlow(false)

    val started: StateFlow<Boolean> = startedState.asStateFlow()

    val onScreen: Flow<Boolean> = combine(startedState, locked) { started, locked -> ConfirmationSurface.choose(started, locked) == ConfirmationSurface.SHEET }

    fun setStarted(value: Boolean) {
        startedState.value = value
    }
}
