package dev.inaki.app.ui.lock

import android.app.Activity
import android.view.WindowManager
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class HideFromRecentsTest {
    private val activity = Robolectric.buildActivity(Activity::class.java).setup().get()

    private val secured get() = activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0

    @Test
    @Config(sdk = [31])
    fun `android 12 secures the window while the lock is on, and frees it when off`() {
        activity.hideFromRecents(true)
        assertTrue(secured)

        activity.hideFromRecents(false)
        assertFalse(secured)
    }

    @Test
    @Config(sdk = [35])
    fun `android 13 and later hide only the snapshot, screenshots stay allowed`() {
        activity.hideFromRecents(true)

        assertFalse(secured)
    }
}
