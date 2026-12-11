package dev.inaki.app.devicetools

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine

/** Whether the app is visible: [started] drives the streams, [onScreen] (started and not locked) the confirmation surface. */
class AppPresence(locked: Flow<Boolean>) {
    private val startedState = MutableStateFlow(false)

    val started: StateFlow<Boolean> = startedState.asStateFlow()

    val onScreen: Flow<Boolean> = combine(startedState, locked) { started, locked -> started && !locked }

    fun setStarted(value: Boolean) {
        startedState.value = value
    }
}
