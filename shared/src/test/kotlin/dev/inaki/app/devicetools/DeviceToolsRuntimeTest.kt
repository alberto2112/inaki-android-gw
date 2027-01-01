package dev.inaki.app.devicetools

import dev.inaki.core.api.AgentToolsAnswer
import dev.inaki.core.api.ApiResult
import dev.inaki.core.devicetools.AgentKey
import dev.inaki.core.devicetools.AgentToolGrant
import dev.inaki.core.devicetools.CallAgent
import dev.inaki.core.devicetools.DeviceTool
import dev.inaki.core.devicetools.DeviceToolCall
import dev.inaki.core.devicetools.DeviceToolErrors
import dev.inaki.core.devicetools.DeviceToolJournal
import dev.inaki.core.devicetools.DeviceToolOutcome
import dev.inaki.core.events.ServerEvent
import dev.inaki.core.events.StreamUpdate
import dev.inaki.core.journal.Journal
import dev.inaki.core.journal.JournalEntry
import dev.inaki.core.journal.JournalOutcome
import dev.inaki.core.journal.JournalStore
import dev.inaki.core.servers.LiveUpdate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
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
    private val name = MutableStateFlow("Pixel")
    private val grants = MutableStateFlow<Map<AgentKey, AgentToolGrant>>(emptyMap())
    private val agents = MutableStateFlow(mapOf("a" to setOf("dev", "ops"), "b" to setOf("dev")))
    private val pruned = mutableListOf<Pair<String, Set<String>>>()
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
        val announced = mutableListOf<Map<String, AgentToolGrant>>()
        val names = mutableListOf<String>()
        val answered = mutableListOf<Pair<String, DeviceToolOutcome>>()
        var legacyClears = 0
        var announceResult: ApiResult<AgentToolsAnswer> = ApiResult.Ok(AgentToolsAnswer(emptyMap(), emptyList()))
        var answerResult: ApiResult<Unit> = ApiResult.Ok(Unit)
        var announceThrows = false

        override suspend fun announce(name: String, grants: Map<String, AgentToolGrant>): ApiResult<AgentToolsAnswer> {
            if (announceThrows) error("boom")
            announced += grants
            names += name
            return announceResult
        }

        override suspend fun clearLegacy(): ApiResult<Unit> {
            legacyClears++
            return ApiResult.Ok(Unit)
        }

        override suspend fun answer(callId: String, outcome: DeviceToolOutcome): ApiResult<Unit> {
            answered += callId to outcome
            return answerResult
        }
    }

    private fun grant(server: String, agent: String, vararg tools: DeviceTool, shared: Boolean = false) {
        grants.value = grants.value + (AgentKey(server, agent) to AgentToolGrant(tools.toSet(), sharedWithOperators = shared))
    }

    private fun api(id: String) = apis.getOrPut(id) { FakeApi() }

    private fun shown(): JsonObject = buildJsonObject { put("shown", true) }

    private fun call(id: String, tool: String = "notify") = DeviceToolCall(
        id, tool, buildJsonObject { put("title", "Hi"); put("text", "There") }, now.plusSeconds(30),
        agent = CallAgent("dev", "Dev"),
    )

    private lateinit var runtime: DeviceToolsRuntime

    /** Where the calls run, when there is such a thing. */
    private var folder: String? = null

    private fun TestScope.start(): Job {
        runtime = DeviceToolsRuntime(
            updates = updates,
            name = name,
            grants = grants,
            agents = agents,
            prune = { server, keep -> pruned += server to keep },
            apiFor = { api(it) },
            serverName = { "name-of-$it" },
            dispatch = { _, call, place ->
                folder?.let(place)
                handler(call)
            },
            journal = journal,
            clock = { now },
        )
        return backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { runtime.run() }
    }

    private suspend fun emit(serverId: String, update: StreamUpdate) = updates.emit(LiveUpdate(serverId, update))

    private suspend fun emitCall(serverId: String, call: DeviceToolCall) =
        emit(serverId, StreamUpdate.Event(ServerEvent.DeviceToolCallRequested(call)))

    @Test
    fun `a connected server gets what each of its listed agents was granted, and only that`() = runTest {
        grant("a", "dev", DeviceTool.NOTIFY, DeviceTool.SEND_SMS, shared = true)
        grant("a", "ops")
        grant("a", "ghost", DeviceTool.NOTIFY)
        grant("b", "dev", DeviceTool.GET_LOCATION)
        start()

        emit("a", StreamUpdate.Connected)

        // ops has nothing on, ghost is not listed by "a", and b's grant is b's.
        val expected = mapOf("dev" to AgentToolGrant(setOf(DeviceTool.NOTIFY, DeviceTool.SEND_SMS), sharedWithOperators = true))
        assertEquals(listOf(expected), api("a").announced)
    }

    @Test
    fun `nothing granted announces an empty snapshot`() = runTest {
        start()

        emit("a", StreamUpdate.Connected)

        assertEquals(listOf(emptyMap()), api("a").announced)
    }

    @Test
    fun `a grant change re-announces to that agent's server only, while connected`() = runTest {
        start()
        emit("a", StreamUpdate.Connected)
        emit("b", StreamUpdate.Connected)
        emit("c", StreamUpdate.Connected)
        emit("c", StreamUpdate.Disconnected(1000, null))

        grant("a", "dev", DeviceTool.NOTIFY)

        assertEquals(listOf(emptyMap(), mapOf("dev" to AgentToolGrant(setOf(DeviceTool.NOTIFY)))), api("a").announced)
        assertEquals(1, api("b").announced.size)
        assertEquals(1, api("c").announced.size)
    }

    @Test
    fun `a new name is said to every server that is connected, and the newest to one that connects later`() = runTest {
        grant("a", "dev", DeviceTool.NOTIFY)
        start()
        emit("a", StreamUpdate.Connected)
        emit("b", StreamUpdate.Connected)

        name.value = "Ana's phone"
        emit("c", StreamUpdate.Connected)

        assertEquals(listOf("Pixel", "Ana's phone"), api("a").names)
        assertEquals(listOf("Pixel", "Ana's phone"), api("b").names)
        assertEquals(listOf("Ana's phone"), api("c").names)
        // What it grants goes with it: the announce is the whole of it.
        assertEquals(setOf("dev"), api("a").announced.last().keys)
    }

    @Test
    fun `turning sharing on and off re-announces the flag with the same tools`() = runTest {
        grant("a", "dev", DeviceTool.NOTIFY)
        start()
        emit("a", StreamUpdate.Connected)

        grant("a", "dev", DeviceTool.NOTIFY, shared = true)
        grant("a", "dev", DeviceTool.NOTIFY, shared = false)

        assertEquals(listOf(false, true, false), api("a").announced.map { it.getValue("dev").sharedWithOperators })
    }

    @Test
    fun `an SMS flag change announces nothing`() = runTest {
        grant("a", "dev", DeviceTool.SEND_SMS)
        start()
        emit("a", StreamUpdate.Connected)

        grants.value = mapOf(AgentKey("a", "dev") to AgentToolGrant(setOf(DeviceTool.SEND_SMS), smsSilent = true, smsContactsOnly = false))

        assertEquals(1, api("a").announced.size)
    }

    @Test
    fun `a change of a server's agent list prunes the vanished agents and re-announces`() = runTest {
        grant("a", "dev", DeviceTool.NOTIFY)
        grant("a", "ops", DeviceTool.NOTIFY)
        start()
        emit("a", StreamUpdate.Connected)

        agents.value = mapOf("a" to setOf("dev"), "b" to setOf("dev"))

        assertEquals(listOf("a" to setOf("dev"), "b" to setOf("dev")), pruned.takeLast(2))
        assertEquals(setOf("dev"), api("a").announced.last().keys)
    }

    @Test
    fun `an older gateway is emptied once per connect and listed as outdated`() = runTest {
        grant("a", "dev", DeviceTool.NOTIFY)
        api("a").announceResult = ApiResult.HttpError(404, "no_encontrado", "x")
        start()

        emit("a", StreamUpdate.Connected)
        grant("a", "dev", DeviceTool.NOTIFY, DeviceTool.GET_LOCATION)

        assertEquals(1, api("a").legacyClears)
        assertEquals(setOf("a"), runtime.outdated.value)

        emit("a", StreamUpdate.Disconnected(1000, null))
        api("a").announceResult = ApiResult.HttpError(405, "metodo_no_permitido", "x")
        emit("a", StreamUpdate.Connected)

        assertEquals(2, api("a").legacyClears)

        api("a").announceResult = ApiResult.Ok(AgentToolsAnswer(emptyMap(), emptyList()))
        emit("a", StreamUpdate.Connected)

        assertEquals(emptySet(), runtime.outdated.value)
        assertEquals(2, api("a").legacyClears)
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
        assertEquals(0, api("a").legacyClears)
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

    private suspend fun emitCancel(serverId: String, callId: String) =
        emit(serverId, StreamUpdate.Event(ServerEvent.DeviceToolCallCancelled(callId)))

    @Test
    fun `a call the server cancels is ended, journaled and not answered`() = runTest {
        start()
        var ended = false
        handler = {
            try {
                awaitCancellation()
            } finally {
                ended = true
            }
        }
        emitCall("a", call("c1"))

        emitCancel("a", "c1")

        assertTrue(ended)
        assertTrue(api("a").answered.isEmpty())
        assertEquals(DeviceToolErrors.CANCELLED, rows.single().summary.substringAfterLast(": "))
        assertEquals(JournalOutcome.FAILED, rows.single().outcome)
        assertTrue("the server stopped waiting" in rows.single().detail)
    }

    @Test
    fun `the folder a command ran in is journaled, also when it was cut`() = runTest {
        folder = "/private/src"
        handler = { if (it.callId == "c1") DeviceToolOutcome.Ok(shown()) else awaitCancellation() }
        start()

        emitCall("a", call("c1", tool = "run_on_user_computer"))
        emitCall("a", call("c2", tool = "run_on_user_computer"))
        emitCancel("a", "c2")

        assertEquals(listOf(true, true), rows.map { "Folder: /private/src" in it.detail })
    }

    @Test
    fun `a cancel only ends that call of that server`() = runTest {
        start()
        val gate = CompletableDeferred<DeviceToolOutcome>()
        handler = { gate.await() }
        emitCall("a", call("c1"))
        emitCall("a", call("c2"))
        emitCall("b", call("c1"))

        emitCancel("a", "c1")
        emitCancel("a", "nobody")
        gate.complete(DeviceToolOutcome.Ok(shown()))

        assertEquals(listOf("c2"), api("a").answered.map { it.first })
        assertEquals(listOf("c1"), api("b").answered.map { it.first })
    }

    @Test
    fun `a cancel that comes after the end changes nothing`() = runTest {
        start()
        emitCall("a", call("c1"))

        emitCancel("a", "c1")

        assertEquals(listOf("c1"), api("a").answered.map { it.first })
        assertEquals(listOf(JournalOutcome.DONE), rows.map { it.outcome })
    }

    @Test
    fun `a call cut because the app closes is journaled too`() = runTest {
        val running = start()
        handler = { awaitCancellation() }
        emitCall("a", call("c1"))

        running.cancelAndJoin()

        assertEquals(DeviceToolErrors.CANCELLED, rows.single().summary.substringAfterLast(": "))
        assertTrue(api("a").answered.isEmpty())
    }

    @Test
    fun `the tools a server does not know are told, until it knows them`() = runTest {
        grant("a", "dev", DeviceTool.NOTIFY, DeviceTool.RUN_ON_USER_COMPUTER)
        grant("a", "ops", DeviceTool.RUN_ON_USER_COMPUTER)
        api("a").announceResult = ApiResult.Ok(AgentToolsAnswer(mapOf("dev" to setOf("notify")), emptyList()))
        start()
        emit("a", StreamUpdate.Connected)

        assertEquals(mapOf("a" to setOf(DeviceTool.RUN_ON_USER_COMPUTER)), runtime.unknownTools.value)

        val all = setOf("notify", "run_on_user_computer")
        api("a").announceResult = ApiResult.Ok(AgentToolsAnswer(mapOf("dev" to all, "ops" to all), emptyList()))
        emit("a", StreamUpdate.Connected)

        assertEquals(emptyMap(), runtime.unknownTools.value)
    }

    @Test
    fun `an agent the server does not know says nothing about its tools`() = runTest {
        grant("a", "dev", DeviceTool.NOTIFY)
        api("a").announceResult = ApiResult.Ok(AgentToolsAnswer(emptyMap(), listOf("dev")))
        start()

        emit("a", StreamUpdate.Connected)

        assertEquals(emptyMap(), runtime.unknownTools.value)
    }
}
