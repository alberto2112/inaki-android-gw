package dev.inaki.app.ui.lock

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import org.junit.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LockPromptModelTest {
    private fun model(store: ViewModelStore) =
        ViewModelProvider.create(store, ViewModelProvider.NewInstanceFactory())[LockPromptModel::class.java]

    @Test
    fun `a rotation remembers the lock screen already asked`() {
        val store = ViewModelStore()
        model(store).autoPrompt.shouldAsk()

        assertFalse(model(store).autoPrompt.shouldAsk())
    }

    @Test
    fun `after the process is gone, the lock screen asks by itself again`() {
        model(ViewModelStore()).autoPrompt.shouldAsk()

        assertTrue(model(ViewModelStore()).autoPrompt.shouldAsk())
    }
}
