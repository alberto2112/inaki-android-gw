package dev.inaki.app.ui.servers

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.inaki.app.ui.chat.parseServerTime
import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.UserDevice
import dev.inaki.core.servers.ServerManager
import dev.inaki.core.servers.ServerRepository
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The person's devices on one server; null when it cannot be asked now. */
interface OwnDevicesSource {
    suspend fun devices(): ApiResult<List<UserDevice>>?
    suspend fun remove(deviceId: String): ApiResult<Unit>?
}

class LiveOwnDevices(private val serverId: String, private val servers: ServerRepository, private val manager: ServerManager) : OwnDevicesSource {
    override suspend fun devices() = api()?.devices()
    override suspend fun remove(deviceId: String) = api()?.removeDevice(deviceId)
    private suspend fun api() = servers.get(serverId)?.let(manager::api)
}

data class OwnDevicesState(
    /** This one first; null until the server answers. */
    val devices: List<UserDevice>? = null,
    val loadFailed: Boolean = false,
    /** The ids being removed. */
    val removing: Set<String> = emptySet(),
    /** The last one that could not be removed. */
    val notRemoved: UserDevice? = null,
)

/** The person's devices on a server, and removing the ones no longer theirs to use (remove-devices S1, S2). */
class OwnDevicesViewModel(private val source: OwnDevicesSource) : ViewModel() {
    private val _state = MutableStateFlow(OwnDevicesState())
    val state: StateFlow<OwnDevicesState> = _state

    init {
        load()
    }

    fun load() {
        _state.update { it.copy(loadFailed = false) }
        viewModelScope.launch {
            val answer = source.devices()
            _state.update { if (answer is ApiResult.Ok) it.copy(devices = answer.value) else it.copy(loadFailed = true) }
        }
    }

    /** This device is not removed from here: that is what removing the server does. */
    fun remove(device: UserDevice) {
        if (device.current || device.id in _state.value.removing) return
        _state.update { it.copy(removing = it.removing + device.id, notRemoved = null) }
        viewModelScope.launch {
            // Leaving the screen does not leave it half asked.
            val answer = withContext(NonCancellable) { source.remove(device.id) }
            val gone = answer is ApiResult.Ok || (answer as? ApiResult.HttpError)?.error == ALREADY_GONE
            _state.update { now ->
                now.copy(
                    devices = if (gone) now.devices?.filterNot { it.id == device.id } else now.devices,
                    removing = now.removing - device.id,
                    notRemoved = if (gone) now.notRemoved else device,
                )
            }
        }
    }

    private companion object {
        const val ALREADY_GONE = "dispositivo_no_encontrado"
    }
}

/** When a device that is not connected was last used. */
sealed interface LastUse {
    data object Never : LastUse
    data object Today : LastUse
    data object Yesterday : LastUse
    data class On(val date: String) : LastUse
}

fun UserDevice.lastUse(
    today: LocalDate = LocalDate.now(),
    zone: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): LastUse {
    val day = parseServerTime(lastUsed, zone)?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() } ?: return LastUse.Never
    return when {
        day >= today -> LastUse.Today // a clock a little ahead is not the future
        day == today.minusDays(1) -> LastUse.Yesterday
        else -> LastUse.On(dayOf(day, today, locale))
    }
}

/** The day as it is said in a sentence, with its year once it is not this year's. */
private fun dayOf(day: LocalDate, today: LocalDate, locale: Locale): String {
    val short = when (locale.language) {
        "es" -> "d 'de' MMMM"
        "fr" -> "d MMMM"
        "en" -> "MMMM d"
        else -> null
    }
    val format = if (short != null && day.year == today.year) DateTimeFormatter.ofPattern(short, locale)
    else DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(locale)
    return format.format(day)
}
