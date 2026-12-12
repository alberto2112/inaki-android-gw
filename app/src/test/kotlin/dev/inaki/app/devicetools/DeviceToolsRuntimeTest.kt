package dev.inaki.app.devicetools

import dev.inaki.core.api.ApiResult
import dev.inaki.core.devicetools.DeviceTool
import dev.inaki.core.devicetools.DeviceToolCall
import dev.inaki.core.devicetools.DeviceToolErrors
import dev.inaki.core.devicetools.DeviceToolJournal
import dev.inaki.core.devicetools.DeviceToolOutcome
import dev.inaki.core.devicetools.DeviceToolSettings
import dev.inaki.core.events.ServerEvent
import dev.inaki.core.events.StreamUpdate
import dev.inaki.core.journal.Journal
import dev.inaki.core.journal.JournalEntry
import dev.inaki.core.journal.JournalOutcome
import dev.inaki.core.journal.JournalStore
import dev.inaki.core.servers.LiveUpdate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class DeviceToolsRuntimeTest {
    private val now = Instant.parse("2026-12-10T12:00:00Z")
    private val updates = MutableSharedFlow<LiveUpdate>(extraBufferCapacity = 16)
    private val settings = MutableStateFlow(DeviceToolSettings(notify = true))
    private val apis = mutableMapOf<String, FakeApi>()
    private val rows = mutableListOf<JournalEntry>()
    private val journal = Journal(
        object : JournalStore {
            override suspend fun insert(entry: JournalEntry) { rows += entry }
            override suspend fun entriesSince(from: Instant) = rows.toList()
            override suspend fun deleteBefore(cutoff: Instant) = Unit
        },
        Clock.fixed(now, ZoneOffset.UTC),
    )
    private var handler: suspend (DeviceToolCall) -> DeviceToolOutcome = { DeviceToolOutcome.Ok(shown()) }

    private class FakeApi : DeviceToolsApi {
        val announced = mutableListOf<Set<DeviceTool>>()
        val shared = mutableListOf<Boolean>()
        val answered = mutableListOf<Pair<String, DeviceToolOutcome>>()
        var announceResult: ApiResult<Set<String>> = ApiResult.Ok(emptySet())
        var answerResult: ApiResult<Unit> = ApiResult.Ok(Unit)
        var announceThrows = false

        override suspend fun announce(tools: Set<DeviceTool>, sharedWithOperators: Boolean): ApiResult<Set<String>> {
            if (announceThrows) error("boom")
            announced += tools
            shared += sharedWithOperators
            return announceResult
        }

        override suspend fun answer(callId: String, outcome: DeviceToolOutcome): ApiResult<Unit> {
            answered += callId to outcome
            return answerResult
        }
    }

    private fun api(id: String) = apis.getOrPut(id) { FakeApi() }

    private fun shown(): JsonObject = buildJsonObject { put("shown", true) }

    private fun call(id: String, tool: String = "notify") = DeviceToolCall(
        id, tool, buildJsonObject { put("title", "Hi"); put("text", "There") }, now.plusSeconds(30),
    )

    private fun TestScope.start() {
        val runtime = DeviceToolsRuntime(
            updates = updates,
            settings = settings,
            apiFor = { api(it) },
            serverName = { "name-of-$it" },
            dispatch = { handler(it) },
            journal = journal,
            clock = { now },
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { runtime.run() }
    }

    private suspend fun emit(serverId: String, update: StreamUpdate) = updates.emit(LiveUpdate(serverId, update))

    private suspend fun emitCall(serverId: String, call: DeviceToolCall) =
        emit(serverId, StreamUpdate.Event(ServerEvent.DeviceToolCallRequested(call)))

    @Test
    fun `a connected server gets the full enabled set`() = runTest {
        settings.value = DeviceToolSettings(notify = true, sendSms = true)
        start()

        emit("a", StreamUpdate.Connected)

        assertEquals(listOf(setOf(DeviceTool.NOTIFY, DeviceTool.SEND_SMS)), api("a").announced)
    }

    @Test
    fun `a switch change re-announces to connected servers only`() = runTest {
        start()
        emit("a", StreamUpdate.Connected)
        emit("b", StreamUpdate.Connected)
        emit("b", StreamUpdate.Disconnected(1000, null))

        settings.value = DeviceToolSettings(notify = true, getLocation = true)

        val both = setOf(DeviceTool.NOTIFY, DeviceTool.GET_LOCATION)
        assertEquals(listOf(setOf(DeviceTool.NOTIFY), both), api("a").announced)
        assertEquals(listOf(setOf(DeviceTool.NOTIFY)), api("b").announced)
    }

    @Test
    fun `turning sharing on and off re-announces the flag with the same tools`() = runTest {
        start()
        emit("a", StreamUpdate.Connected)

        settings.value = settings.value.copy(shareWithOperators = true)
        settings.value = settings.value.copy(shareWithOperators = false)

        assertEquals(listOf(false, true, false), api("a").shared)
        assertEquals(1, api("a").announced.toSet().size)
    }

    @Test
    fun `a change that is not a tool switch announces nothing`() = runTest {
        start()
        emit("a", StreamUpdate.Connected)

        settings.value = settings.value.copy(smsSilent = true, background = true)

        assertEquals(1, api("a").announced.size)
    }

    @Test
    fun `a failed announce is survived and retried on the next connect`() = runTest {
        start()
        api("a").announceThrows = true
        emit("a", StreamUpdate.Connected)
        api("a").announceThrows = false
        api("a").announceResult = ApiResult.HttpError(500, "x", "x")
        emit("a", StreamUpdate.Connected)
        emit("a", StreamUpdate.Disconnected(1000, null))
        emit("a", StreamUpdate.Connected)

        assertEquals(2, api("a").announced.size)
    }

    @Test
    fun `a call is run, answered to its server and journaled with the server name`() = runTest {
        start()
        val outcome: DeviceToolOutcome = DeviceToolOutcome.Ok(shown())
        handler = { outcome }

        emitCall("a", call("c1"))

        assertEquals(listOf("c1" to outcome), api("a").answered)
        assertEquals(listOf(DeviceToolJournal.entry(call("c1"), outcome, "name-of-a", now)), rows)
    }

    @Test
    fun `a refused call is answered and journaled as refused`() = runTest {
        start()
        handler = { DeviceToolOutcome.Error(DeviceToolErrors.TOOL_DISABLED) }

        emitCall("a", call("c1"))

        assertEquals(DeviceToolOutcome.Error(DeviceToolErrors.TOOL_DISABLED), api("a").answered.single().second)
        assertEquals(JournalOutcome.REFUSED, rows.single().outcome)
    }

    @Test
    fun `an answer the server refuses is dropped and the next call still works`() = runTest {
        start()
        api("a").answerResult = ApiResult.HttpError(404, "llamada_desconocida", "late")

        emitCall("a", call("late"))
        api("a").answerResult = ApiResult.Ok(Unit)
        emitCall("a", call("next"))

        assertEquals(listOf("late", "next"), api("a").answered.map { it.first })
        assertEquals(2, rows.size)
    }

    @Test
    fun `a slow call of one server does not hold back another server`() = runTest {
        start()
        val gate = CompletableDeferred<DeviceToolOutcome>()
        handler = { if (it.callId == "slow") gate.await() else DeviceToolOutcome.Ok(shown()) }

        emitCall("a", call("slow", "send_sms"))
        emitCall("b", call("fast"))

        assertEquals(listOf("fast"), api("b").answered.map { it.first })
        assertTrue(api("a").answered.isEmpty())

        gate.complete(DeviceToolOutcome.Error(DeviceToolErrors.REJECTED_BY_USER))

        assertEquals(listOf("slow"), api("a").answered.map { it.first })
        assertEquals(2, rows.size)
    }

    @Test
    fun `a call that crashes is answered at once with internal_error and journaled as failed`() = runTest {
        start()
        handler = { throw IllegalStateException("secret detail") }

        emitCall("a", call("c1"))

        val expected: DeviceToolOutcome = DeviceToolOutcome.Error("internal_error", "IllegalStateException")
        assertEquals(listOf("c1" to expected), api("a").answered)
        assertEquals(JournalOutcome.FAILED, rows.single().outcome)
        assertEquals("name-of-a", rows.single().server)
        assertTrue("secret detail" !in rows.single().detail)
    }
}
