package dev.inaki.app.ui.servers

import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.UserDevice
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

/** The person's devices on a server (remove-devices S1, S2). */
@OptIn(ExperimentalCoroutinesApi::class)
class OwnDevicesViewModelTest {
    private val mac = UserDevice("mac", "Mac de Marta", "macos", connected = true, current = true)
    private val phone = UserDevice("phone", "Pixel 8", "android", connected = true)
    private val old = UserDevice("old", "Pixel 8", "android", lastUsed = "2026-10-03T08:00:00Z")

    private class Source(var list: ApiResult<List<UserDevice>>?) : OwnDevicesSource {
        val removed = mutableListOf<String>()
        var answer: ApiResult<Unit>? = ApiResult.Ok(Unit)
        var gate: CompletableDeferred<Unit>? = null
        override suspend fun devices() = list
        override suspend fun remove(deviceId: String): ApiResult<Unit>? {
            removed += deviceId
            gate?.await()
            return answer
        }
    }

    private val source = Source(ApiResult.Ok(listOf(mac, phone, old)))

    @BeforeTest
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `removing one takes out that one, not another of the same name`() {
        val viewModel = OwnDevicesViewModel(source)
        assertEquals(listOf(mac, phone, old), viewModel.state.value.devices)

        source.gate = CompletableDeferred()
        viewModel.remove(old)
        viewModel.remove(old) // pressed twice
        assertEquals(setOf("old"), viewModel.state.value.removing)
        assertEquals(listOf(mac, phone, old), viewModel.state.value.devices)
        source.gate!!.complete(Unit)

        assertEquals(listOf("old"), source.removed)
        assertEquals(OwnDevicesState(listOf(mac, phone)), viewModel.state.value)
    }

    @Test
    fun `this device is not removed from the list`() {
        OwnDevicesViewModel(source).remove(mac)

        assertTrue(source.removed.isEmpty())
    }

    @Test
    fun `one that could not be removed stays and is told, until the next try`() {
        val viewModel = OwnDevicesViewModel(source)
        for (failure in listOf(ApiResult.NetworkError(IOException("x")), ApiResult.HttpError(500, "error_interno", "x"), null)) {
            source.answer = failure
            viewModel.remove(old)
            assertEquals(OwnDevicesState(listOf(mac, phone, old), notRemoved = old), viewModel.state.value)
        }

        source.answer = ApiResult.Ok(Unit)
        viewModel.remove(old)
        assertNull(viewModel.state.value.notRemoved)
    }

    @Test
    fun `one that was already gone leaves the list`() {
        source.answer = ApiResult.HttpError(404, "dispositivo_no_encontrado", "x")
        val viewModel = OwnDevicesViewModel(source)

        viewModel.remove(old)

        assertEquals(OwnDevicesState(listOf(mac, phone)), viewModel.state.value)
    }

    @Test
    fun `a list that could not be read can be asked again`() {
        source.list = null
        val viewModel = OwnDevicesViewModel(source)
        assertEquals(OwnDevicesState(loadFailed = true), viewModel.state.value)

        source.list = ApiResult.Ok(listOf(mac))
        viewModel.load()

        assertEquals(OwnDevicesState(listOf(mac)), viewModel.state.value)
    }

    @Test
    fun `the last use is said by its day here`() {
        val today = LocalDate.of(2026, 12, 31)
        fun said(at: String?, locale: Locale = Locale.forLanguageTag("es-ES")) =
            UserDevice("x", "X", lastUsed = at).lastUse(today, ZoneId.of("Europe/Paris"), locale)

        assertEquals(LastUse.Never, said(null))
        assertEquals(LastUse.Today, said("2026-12-30T23:30:00Z"))
        assertEquals(LastUse.Yesterday, said("2026-12-30T08:00:00Z"))
        assertEquals(LastUse.On("3 de octubre"), said("2026-10-03T08:00:00Z"))
        assertEquals(LastUse.On("October 3"), said("2026-10-03T08:00:00Z", Locale.US))
        assertEquals(LastUse.On("3 octobre"), said("2026-10-03T08:00:00Z", Locale.FRANCE))
        assertEquals(LastUse.On("3 de octubre de 2025"), said("2025-10-03T08:00:00Z"))
    }
}
