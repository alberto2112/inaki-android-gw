package dev.inaki.app.ui.settings

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import dev.inaki.app.data.view.FolderStyle
import dev.inaki.app.data.view.ListStyle
import dev.inaki.app.data.view.SessionGrouping
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.inaki.app.data.devicetools.DeviceToolSettingsStore
import dev.inaki.app.data.lock.LockSettings
import dev.inaki.app.data.media.MediaCacheLimit
import dev.inaki.core.devicetools.DeviceToolSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SettingsScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Before fun setMain() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After fun resetMain() = Dispatchers.resetMain()

    private class FakeLock(initial: LockSettings = LockSettings()) : LockControl {
        val state = MutableStateFlow(initial)
        var enabled = 0
        var disabled = 0
        var timeout: Int? = null
        override val settings: Flow<LockSettings> = state
        override fun enable(onNoDeviceLock: () -> Unit) { enabled++ }
        override fun disable() { disabled++ }
        override fun setTimeout(minutes: Int) { timeout = minutes }
    }

    private class FakeStore(initial: DeviceToolSettings = DeviceToolSettings()) : DeviceToolSettingsStore {
        val state = MutableStateFlow(initial)
        override val settings: Flow<DeviceToolSettings> = state
        override suspend fun update(transform: (DeviceToolSettings) -> DeviceToolSettings) {
            state.value = transform(state.value)
        }
    }

    @Test fun `this phone is given a name, or back its own`() {
        var name by mutableStateOf("Ana's phone")
        val given = mutableListOf<String>()
        compose.setContent { SettingsScreen(lock = FakeLock(), onBack = {}, deviceName = DeviceNameSetting(name, own = "Pixel 8") { given += it; name = it.ifBlank { "Pixel 8" } }) }

        compose.onNodeWithText("Name of this device").performClick()
        compose.onNodeWithText("Your other devices and your agents know it by this name.").assertExists()
        compose.onNodeWithText("Save").assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextReplacement("Travel phone")
        compose.onNodeWithText("Save").performClick()
        compose.onNodeWithText("Travel phone").assertExists()

        compose.onNodeWithText("Name of this device").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("")
        compose.onNodeWithText("It will be called “Pixel 8”.").assertExists()
        compose.onNodeWithText("Save").performClick()

        compose.onNodeWithText("Pixel 8").assertExists()
        assertEquals(listOf("Travel phone", ""), given)
    }

    @Test fun `picking a language in the dialog reports its tag`() {
        var picked: String? = "unset"
        compose.setContent { SettingsScreen(lock = FakeLock(), onBack = {}, language = null, onLanguage = { picked = it }) }
        compose.onNodeWithText("System default").assertExists()
        compose.onNodeWithText("Language").performClick()
        compose.onNodeWithText("Español").performClick()
        assertEquals("es", picked)
    }

    @Test fun `the lock row still toggles the lock exactly as before`() {
        val lock = FakeLock()
        compose.setContent { SettingsScreen(lock = lock, onBack = {}) }
        compose.onNodeWithText("Lock with fingerprint or PIN").performClick()
        assertEquals(1, lock.enabled)
    }

    /** Group sessions: the stored choice is selected and picking another reports it. */
    @Test fun `the Group sessions choice shows the stored value and reports the one picked`() {
        val asked = mutableListOf<SessionGrouping>()
        compose.setContent { SettingsScreen(lock = FakeLock(), onBack = {}, grouping = SessionGrouping.SERVER, onGrouping = { asked += it }) }
        compose.onNodeWithText("By server").assertIsSelected()
        compose.onNodeWithText("One tab per server").assertExists()
        compose.onNodeWithText("Ungrouped").assertIsNotSelected()
        compose.onNodeWithText("By agent").assertIsNotSelected().performClick()
        assertEquals(listOf(SessionGrouping.AGENT), asked)
    }

    /** chat-list-cards S7: the last message switch shows the stored value and asks for the opposite. */
    @Test fun `the Show the last message switch reports the value it is turned to`() {
        val asked = mutableListOf<Boolean>()
        compose.setContent { SettingsScreen(lock = FakeLock(), onBack = {}, lastMessagePreview = true, onLastMessagePreview = { asked += it }) }
        compose.onNodeWithText("Show the last message").assertIsOn().performClick()
        assertEquals(listOf(false), asked)
    }

    /** audio-cascade S1: the cascade switch shows the stored value and asks for the opposite. */
    @Test fun `the Play in cascade switch reports the value it is turned to`() {
        val asked = mutableListOf<Boolean>()
        compose.setContent { SettingsScreen(lock = FakeLock(), onBack = {}, audioCascade = false, onAudioCascade = { asked += it }) }
        compose.onNodeWithText("When an audio ends, the next one of the session or the library starts.").assertExists()
        compose.onNodeWithText("Play in cascade").assertIsOff().performClick()
        assertEquals(listOf(true), asked)
    }

    /** audio-autoplay S6: the discreet auto-play switch, in the Audio category, shows the stored value and asks for the opposite. */
    @Test fun `the Discreet auto-play switch reports the value it is turned to`() {
        val asked = mutableListOf<Boolean>()
        compose.setContent {
            SettingsScreen(lock = FakeLock(), onBack = {}, audioCascade = false, discreetAutoPlay = true, onDiscreetAutoPlay = { asked += it })
        }
        compose.onNodeWithText("Only plays with headphones connected and the phone not silenced or on vibrate.").assertExists()
        compose.onNodeWithText("Discreet auto-play").assertIsOn().performClick()
        assertEquals(listOf(false), asked)
    }

    /** The side player switch, in the Audio category, shows the stored value and asks for the opposite. */
    @Test fun `the Side player switch reports the value it is turned to`() {
        val asked = mutableListOf<Boolean>()
        compose.setContent { SettingsScreen(lock = FakeLock(), onBack = {}, sidePlayer = false, onSidePlayer = { asked += it }) }
        compose.onNodeWithText("Side player").assertIsOff().performClick()
        assertEquals(listOf(true), asked)
    }

    @Test fun `without the cascade value there is no Audio category`() {
        compose.setContent { SettingsScreen(lock = FakeLock(), onBack = {}) }
        compose.onNodeWithText("Audio").assertDoesNotExist()
    }

    /** list-styles: one thumbnail per style, the current one selected; picking another reports it. */
    @Test fun `the list style thumbnails show the current style and report the one picked`() {
        val asked = mutableListOf<ListStyle>()
        compose.setContent { SettingsScreen(lock = FakeLock(), onBack = {}, listStyle = ListStyle.CARDS, onListStyle = { asked += it }) }
        compose.onNodeWithText("Chat list").assertExists()
        compose.onNodeWithText("Cards").assertIsSelected()
        compose.onNodeWithText("Airy").assertIsNotSelected().performClick()
        assertEquals(listOf(ListStyle.AIR), asked)
    }

    /** session-folders S7: one thumbnail per look, the chosen one selected and explained. */
    @Test fun `the folder style thumbnails show the current look and report the one picked`() {
        val asked = mutableListOf<FolderStyle>()
        compose.setContent { SettingsScreen(lock = FakeLock(), onBack = {}, folderStyle = FolderStyle.THREAD, onFolderStyle = { asked += it }) }
        compose.onNodeWithText("Thread").assertIsSelected()
        compose.onNodeWithText("The sessions hang from a line and the folder shows its agents.").assertExists()
        compose.onNodeWithText("Header").assertIsNotSelected().performClick()
        compose.onNodeWithText("Card").performClick()
        assertEquals(listOf(FolderStyle.HEADER, FolderStyle.CARD), asked)
    }

    @Test fun `without a style there are no list style thumbnails`() {
        compose.setContent { SettingsScreen(lock = FakeLock(), onBack = {}) }
        compose.onNodeWithText("List style").assertDoesNotExist()
    }

    @Test fun `without a value there is no Servers in tabs row`() {
        compose.setContent { SettingsScreen(lock = FakeLock(), onBack = {}) }
        compose.onNodeWithText("Servers in tabs").assertDoesNotExist()
    }

    @Test fun `without the callback there is no Device tools row`() {
        compose.setContent { SettingsScreen(lock = FakeLock(), onBack = {}) }
        compose.onNodeWithText("Device tools").assertDoesNotExist()
    }

    @Test fun `the Device tools row opens the page`() {
        var opened = 0
        compose.setContent { SettingsScreen(lock = FakeLock(), onBack = {}, onOpenDeviceTools = { opened++ }) }
        compose.onNodeWithText("Device tools").performClick()
        assertEquals(1, opened)
    }

    private fun deviceTools(store: FakeStore = FakeStore()) =
        DeviceToolsViewModel(store, MutableStateFlow(emptyMap()), DeviceToolPermissions(34))

    @Test fun `the Journal button calls onOpenJournal`() {
        var opened = 0
        compose.setContent { DeviceToolsScreen(deviceTools(), onBack = {}, onOpenJournal = { opened++ }) }
        compose.onNodeWithText("Journal").performClick()
        assertEquals(1, opened)
    }

    @Test fun `the phone-wide page shows background mode and no per-agent switch`() {
        compose.setContent { DeviceToolsScreen(deviceTools(), onBack = {}, onOpenJournal = {}) }
        compose.onNodeWithText("Which tools each agent may use", substring = true).assertExists()
        for (perAgent in listOf("notify", "get_location", "send_sms", "find_contact", "Send without asking", "Contacts only")) {
            compose.onNodeWithText(perAgent).assertDoesNotExist()
        }
    }

    // --- categories (settings-categories S1) ----------------------------------------------

    private fun top(text: String): Float = compose.onNodeWithText(text).getUnclippedBoundsInRoot().top.value

    @Test fun `the categories appear in order, each with its own rows`() {
        compose.setContent {
            SettingsScreen(
                lock = FakeLock(),
                onBack = {},
                onOpenDeviceTools = {},
                grouping = SessionGrouping.NONE,
                lastMessagePreview = false,
                listStyle = ListStyle.AIR,
                onLanguage = {},
                storage = Storage().settings(),
                audioCascade = false,
                discreetAutoPlay = true,
            )
        }
        val general = top("General")
        val chatList = top("Chat list")
        val audio = top("Audio")
        val privacy = top("Privacy and security")
        val storage = top("Storage")
        assertTrue(general < chatList && chatList < audio && audio < privacy && privacy < storage, "$general $chatList $audio $privacy $storage")
        assertTrue(top("Play in cascade") in audio..privacy)
        assertTrue(top("Discreet auto-play") in top("Play in cascade")..privacy)
        assertTrue(top("Language") in general..chatList)
        assertTrue(top("List style") in chatList..privacy)
        assertTrue(top("Group sessions") in chatList..privacy)
        assertTrue(top("Show the last message") in chatList..audio)
        assertTrue(top("Lock with fingerprint or PIN") in privacy..storage)
        assertTrue(top("Device tools") in privacy..storage)
        assertTrue(top("Media cache limit") > storage)
    }

    @Test fun `without a language callback there is no General category`() {
        compose.setContent { SettingsScreen(lock = FakeLock(), onBack = {}, grouping = SessionGrouping.NONE) }
        compose.onNodeWithText("General").assertDoesNotExist()
        compose.onNodeWithText("Chat list").assertExists()
    }

    @Test fun `the lock timeouts unfold inside Privacy and security`() {
        val lock = FakeLock(LockSettings(enabled = true))
        compose.setContent { SettingsScreen(lock = lock, onBack = {}, storage = Storage().settings()) }
        val privacy = top("Privacy and security")
        val storage = top("Storage")
        assertTrue(top("Lock with fingerprint or PIN") in privacy..storage)
        assertTrue(top("Ask again after") in top("Lock with fingerprint or PIN")..storage)
        compose.onNodeWithText("15 min in the background").performClick()
        assertEquals(15, lock.timeout)
        assertTrue(top("15 min in the background") in privacy..storage)
    }

    // --- storage (agent file delivery S5) ------------------------------------------------

    private class Storage(var limit: MediaCacheLimit = MediaCacheLimit.GB2, var usage: Long = 3_000_000) {
        var chosen: MediaCacheLimit? = null
        var cleared = 0
        fun settings() = StorageSettings(limit, usage, onLimit = { chosen = it }, onClear = { cleared++ })
    }

    @Test fun `the storage section shows the limit and the usage`() {
        val storage = Storage()
        compose.setContent { SettingsScreen(lock = FakeLock(), onBack = {}, storage = storage.settings()) }

        compose.onNodeWithText("Storage").assertExists()
        compose.onNodeWithText("Media cache limit").assertExists()
        compose.onAllNodesWithText("2 GB").assertCountEquals(2)
        compose.onNodeWithText("Clear cache").assertExists()
        compose.onNodeWithText("in use", substring = true).assertExists()
    }

    @Test fun `there is no storage section without a cache`() {
        compose.setContent { SettingsScreen(lock = FakeLock(), onBack = {}) }

        compose.onNodeWithText("Storage").assertDoesNotExist()
    }

    @Test fun `sliding to a stop reports that limit`() {
        val storage = Storage()
        compose.setContent { SettingsScreen(lock = FakeLock(), onBack = {}, storage = storage.settings()) }

        compose.onNodeWithTag(CACHE_LIMIT_SLIDER_TAG).performSemanticsAction(SemanticsActions.SetProgress) { it(3f) }

        assertEquals(MediaCacheLimit.UNLIMITED, storage.chosen)
        compose.onAllNodesWithText("Unlimited").assertCountEquals(2)
    }

    @Test fun `sliding back to the current limit changes nothing`() {
        val storage = Storage()
        compose.setContent { SettingsScreen(lock = FakeLock(), onBack = {}, storage = storage.settings()) }

        compose.onNodeWithTag(CACHE_LIMIT_SLIDER_TAG).performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }

        assertEquals(null, storage.chosen)
    }

    @Test fun `a limit shows how much of it is used`() {
        val storage = Storage(usage = 1_000_000_000)
        compose.setContent { SettingsScreen(lock = FakeLock(), onBack = {}, storage = storage.settings()) }

        compose.onNodeWithText("of 2 GB in use", substring = true).assertExists()
    }

    @Test fun `clearing the cache asks first`() {
        val storage = Storage()
        compose.setContent { SettingsScreen(lock = FakeLock(), onBack = {}, storage = storage.settings()) }

        compose.onNodeWithText("Clear cache").performClick()
        assertEquals(0, storage.cleared)
        compose.onNodeWithText("Clear the media cache?").assertExists()
        compose.onNode(hasText("Clear") and hasAnyAncestor(isDialog())).performClick()

        assertEquals(1, storage.cleared)
    }

    @Test fun `cancelling the confirmation clears nothing`() {
        val storage = Storage()
        compose.setContent { SettingsScreen(lock = FakeLock(), onBack = {}, storage = storage.settings()) }

        compose.onNodeWithText("Clear cache").performClick()
        compose.onNodeWithText("Cancel").performClick()

        assertEquals(0, storage.cleared)
    }

    @Test fun `the app version closes the page`() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName
        compose.setContent { SettingsScreen(lock = FakeLock(), onBack = {}, storage = Storage().settings()) }

        val text = compose.onNodeWithText("Version $version").getUnclippedBoundsInRoot()
        val lastRow = compose.onNodeWithText("Clear cache").getUnclippedBoundsInRoot()
        assertTrue(text.top >= lastRow.bottom)
    }
}
