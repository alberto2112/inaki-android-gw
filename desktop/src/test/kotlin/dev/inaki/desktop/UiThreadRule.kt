package dev.inaki.desktop

import javax.swing.SwingUtilities
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.rules.TestWatcher
import org.junit.runner.Description

/**
 * Runs `viewModelScope` on the thread the screens are drawn on in a test, like the app: with a real
 * server and database, a dispatcher without a thread of its own would have several changing the same state.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class UiThreadRule : TestWatcher() {
    private object UiThread : CoroutineDispatcher() {
        override fun isDispatchNeeded(context: CoroutineContext) = !SwingUtilities.isEventDispatchThread()
        override fun dispatch(context: CoroutineContext, block: Runnable) = SwingUtilities.invokeLater(block)
    }

    override fun starting(description: Description) = Dispatchers.setMain(UiThread)
    override fun finished(description: Description) = Dispatchers.resetMain()
}
