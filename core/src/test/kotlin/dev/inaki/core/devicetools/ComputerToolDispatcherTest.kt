package dev.inaki.core.devicetools

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Test
import java.time.Duration
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame

/** `run_on_user_computer` (desktop-tools S1, S2, S4-S6), and `take_screenshot` on a computer. */
@OptIn(ExperimentalCoroutinesApi::class)
class ComputerToolDispatcherTest {
    private var now = Instant.parse("2027-01-01T10:00:00Z")
    private val dev = AgentKey("s1", "dev")
    private var grant = AgentToolGrant(setOf(DeviceTool.RUN_ON_USER_COMPUTER))
    private val jpeg = byteArrayOf(1, 2, 3)
    private var capture: CaptureResult = CaptureResult.Taken(jpeg)
    private var captures = 0
    private val shown = mutableListOf<ScreenConfirmationRequest>()
    private val ran = mutableListOf<CommandRequest>()
    private val asked = mutableListOf<CommandConfirmationRequest>()
    private var answer: suspend () -> Confirmation = { Confirmation.APPROVED }
    private var result: CommandResult = CommandResult.Ended(0, "hi\n", timedOut = false, truncated = false)

    private val dispatcher = ComputerToolDispatcher(
        grant = { key -> if (key == dev) grant else AgentToolGrant() },
        runner = object : CommandRunner {
            override val os = "macOS 26"
            override fun folder(asked: String?) = if (asked == "/nowhere") null else asked ?: "/Users/ana"
            override suspend fun run(request: CommandRequest): CommandResult {
                ran += request
                return result
            }
        },
        screenshots = {
            captures += 1
            capture
        },
        name = { "Studio" },
        confirmer = { request ->
            if (request is ScreenConfirmationRequest) shown += request else asked += assertIs<CommandConfirmationRequest>(request)
            answer()
        },
        clock = { now },
    )

    private fun call(
        args: JsonObject = buildJsonObject { put("command", "ls"); put("timeout", 60) },
        tool: String = "run_on_user_computer",
        agent: CallAgent? = CallAgent("dev", "Dev"),
        requestedBy: Requester? = null,
        // What the server gives: 120 s to answer, the command's time and 10 s more.
        expires: Instant? = now.plusSeconds(120 + 60 + 10),
    ) = DeviceToolCall("c1", tool, args, expires, requestedBy, agent)

    private suspend fun error(call: DeviceToolCall) = assertIs<DeviceToolOutcome.Error>(dispatcher.handle("s1", call)).error

    @Test
    fun `an approved command runs and answers with what it printed`() = runTest {
        result = CommandResult.Ended(3, "boom", timedOut = false, truncated = true)

        val outcome = assertIs<DeviceToolOutcome.Ok>(dispatcher.handle("s1", call()))

        assertEquals(listOf(CommandRequest("ls", "/Users/ana", Duration.ofSeconds(60))), ran)
        assertEquals(
            buildJsonObject {
                put("exit_code", 3); put("output", "boom"); put("timed_out", false); put("truncated", true)
                put("computer", "Studio"); put("os", "macOS 26")
            },
            outcome.result,
        )
    }

    private fun screenshot(requestedBy: Requester? = null, expires: Instant? = now.plusSeconds(120)) =
        call(JsonObject(emptyMap()), "take_screenshot", requestedBy = requestedBy, expires = expires)

    @Test
    fun `an approved screenshot is the one that was shown`() = runTest {
        grant = AgentToolGrant(setOf(DeviceTool.TAKE_SCREENSHOT))
        // Whatever is on the screen by then is not what was approved.
        answer = { Confirmation.APPROVED.also { capture = CaptureResult.Taken(byteArrayOf(9)) } }

        val outcome = assertIs<DeviceToolOutcome.Image>(dispatcher.handle("s1", screenshot()))

        assertSame(jpeg, outcome.jpeg)
        assertEquals(1, captures)
        val question = shown.single()
        assertSame(jpeg, question.jpeg)
        assertEquals(CallAgent("dev", "Dev"), question.agent)
        // The rest is to send it.
        assertEquals(now.plusSeconds(90), question.expiresAt)
    }

    @Test
    fun `a rejected screenshot does not leave`() = runTest {
        grant = AgentToolGrant(setOf(DeviceTool.TAKE_SCREENSHOT))
        answer = { Confirmation.REJECTED }

        assertEquals("rejected_by_user", error(screenshot()))
    }

    @Test
    fun `without asking the screenshot is sent at once`() = runTest {
        grant = AgentToolGrant(setOf(DeviceTool.TAKE_SCREENSHOT), screenshotSilent = true)

        assertSame(jpeg, assertIs<DeviceToolOutcome.Image>(dispatcher.handle("s1", screenshot())).jpeg)
        assertEquals(emptyList(), shown)
    }

    @Test
    fun `commands without asking say nothing of the screenshots`() = runTest {
        grant = AgentToolGrant(setOf(DeviceTool.TAKE_SCREENSHOT), commandSilent = true)

        dispatcher.handle("s1", screenshot())

        assertEquals(1, shown.size)
    }

    @Test
    fun `nothing is captured without the grant, for another user it is not shared with, or too late`() = runTest {
        assertEquals("tool_disabled", error(screenshot()))

        grant = AgentToolGrant(setOf(DeviceTool.TAKE_SCREENSHOT), screenshotSilent = true)
        assertEquals("tool_disabled", error(screenshot(requestedBy = Requester("u2", "Bob"))))
        assertEquals("screenshot_failed", error(screenshot(expires = now.minusSeconds(1))))

        assertEquals(0, captures)
    }

    @Test
    fun `a screenshot that could not be taken is not asked about`() = runTest {
        grant = AgentToolGrant(setOf(DeviceTool.TAKE_SCREENSHOT))

        capture = CaptureResult.PermissionDenied
        assertEquals("permission_denied", error(screenshot()))
        capture = CaptureResult.Failed(DeviceToolErrors.SCREENSHOT_FAILED, "no")
        assertEquals("screenshot_failed", error(screenshot()))

        assertEquals(emptyList(), shown)
    }

    @Test
    fun `a command cut at its time has no exit code`() = runTest {
        result = CommandResult.Ended(null, "half", timedOut = true, truncated = false)

        val outcome = assertIs<DeviceToolOutcome.Ok>(dispatcher.handle("s1", call()))

        assertEquals(JsonNull, outcome.result["exit_code"])
        assertEquals(JsonPrimitive(true), outcome.result["timed_out"])
    }

    @Test
    fun `the question says who asks, what and where, and until when`() = runTest {
        dispatcher.handle("s1", call(buildJsonObject { put("command", "make\n"); put("working_dir", "/src"); put("timeout", 60) }))

        assertEquals(
            listOf(CommandConfirmationRequest("make\n", "/src", now.plusSeconds(120), agent = CallAgent("dev", "Dev"))),
            asked,
        )
    }

    @Test
    fun `nothing runs unless the tool is on for that agent`() = runTest {
        assertEquals(DeviceToolErrors.TOOL_DISABLED, error(call(agent = null)))
        assertEquals(DeviceToolErrors.TOOL_DISABLED, error(call(agent = CallAgent("ops", "Ops"))))
        assertEquals(DeviceToolErrors.TOOL_DISABLED, assertIs<DeviceToolOutcome.Error>(dispatcher.handle("s2", call())).error)
        grant = AgentToolGrant(commandSilent = true)
        assertEquals(DeviceToolErrors.TOOL_DISABLED, error(call()))

        assertEquals(emptyList(), ran)
        assertEquals(emptyList(), asked)
    }

    @Test
    fun `another user runs nothing while the agent is not shared`() = runTest {
        grant = grant.copy(commandSilent = true)

        assertEquals(DeviceToolErrors.TOOL_DISABLED, error(call(requestedBy = Requester("luis", "Luis"))))

        assertEquals(emptyList(), ran)
    }

    @Test
    fun `what another operator asks for says who it is`() = runTest {
        val luis = Requester("luis", "Luis")
        grant = AgentToolGrant(setOf(DeviceTool.RUN_ON_USER_COMPUTER, DeviceTool.TAKE_SCREENSHOT), sharedWithOperators = true)

        assertIs<DeviceToolOutcome.Ok>(dispatcher.handle("s1", call(requestedBy = luis)))
        assertIs<DeviceToolOutcome.Image>(dispatcher.handle("s1", screenshot(requestedBy = luis)))
        assertEquals(listOf<Requester?>(luis, luis), listOf(asked.single().requestedBy, shown.single().requestedBy))

        answer = { Confirmation.REJECTED }
        assertEquals("rejected_by_user", error(call(requestedBy = luis)))
        assertEquals(1, ran.size)
    }

    @Test
    fun `without asking holds for the other operators too`() = runTest {
        val luis = Requester("luis", "Luis")
        grant = AgentToolGrant(
            setOf(DeviceTool.RUN_ON_USER_COMPUTER, DeviceTool.TAKE_SCREENSHOT),
            sharedWithOperators = true, commandSilent = true, screenshotSilent = true,
        )

        assertIs<DeviceToolOutcome.Ok>(dispatcher.handle("s1", call(requestedBy = luis)))
        assertIs<DeviceToolOutcome.Image>(dispatcher.handle("s1", screenshot(requestedBy = luis)))

        assertEquals(0, asked.size + shown.size)
    }

    @Test
    fun `the tools of the phone are not run here`() = runTest {
        grant = AgentToolGrant(DeviceTool.entries.toSet())

        for (tool in DeviceTool.entries - setOf(DeviceTool.RUN_ON_USER_COMPUTER, DeviceTool.TAKE_SCREENSHOT)) assertEquals(DeviceToolErrors.TOOL_DISABLED, error(call(tool = tool.wire)))
        assertEquals(DeviceToolErrors.INVALID_ARGS, error(call(tool = "format_disk")))

        assertEquals(emptyList(), ran)
    }

    @Test
    fun `rejected, it does not run`() = runTest {
        answer = { Confirmation.REJECTED }

        assertEquals(DeviceToolErrors.REJECTED_BY_USER, error(call()))

        assertEquals(emptyList(), ran)
    }

    @Test
    fun `not answered while the server still waits for the command, it does not run`() = runTest {
        answer = { CompletableDeferred<Confirmation>().await() }

        assertEquals(DeviceToolErrors.CONFIRMATION_TIMEOUT, error(call()))

        assertEquals(120_000, currentTime)
        assertEquals(emptyList(), ran)
    }

    @Test
    fun `approved after the computer slept past its time, it does not run`() = runTest {
        answer = {
            now = now.plusSeconds(3600)
            Confirmation.APPROVED
        }

        assertEquals(DeviceToolErrors.START_FAILED, error(call()))

        assertEquals(emptyList(), ran)
    }

    @Test
    fun `without asking it runs at once, but not one that comes too late`() = runTest {
        grant = grant.copy(commandSilent = true)

        assertIs<DeviceToolOutcome.Ok>(dispatcher.handle("s1", call()))
        assertEquals(DeviceToolErrors.START_FAILED, error(call(expires = now.minusSeconds(1))))

        assertEquals(1, ran.size)
        assertEquals(emptyList(), asked)
    }

    @Test
    fun `a folder that is not there is told before asking`() = runTest {
        assertEquals(DeviceToolErrors.INVALID_WORKING_DIR, error(call(buildJsonObject { put("command", "ls"); put("working_dir", "/nowhere") })))

        assertEquals(emptyList(), asked)
        assertEquals(emptyList(), ran)
    }

    @Test
    fun `wrong arguments run nothing`() = runTest {
        val wrong = listOf(
            JsonObject(emptyMap()),
            buildJsonObject { put("command", "  ") },
            buildJsonObject { put("command", 3) },
            buildJsonObject { put("command", JsonArray(listOf(JsonPrimitive("ls")))) },
            buildJsonObject { put("command", "ls"); put("timeout", 0) },
            buildJsonObject { put("command", "ls"); put("timeout", 901) },
            buildJsonObject { put("command", "ls"); put("timeout", "60") },
            buildJsonObject { put("command", "ls"); put("working_dir", " ") },
            buildJsonObject { put("command", "ls"); put("working_dir", 3) },
            buildJsonObject { put("command", JsonNull) },
        )
        for (args in wrong) assertEquals(DeviceToolErrors.INVALID_ARGS, error(call(args)), "$args")

        assertEquals(emptyList(), asked)
        assertEquals(emptyList(), ran)
    }

    @Test
    fun `an argument it does not know runs nothing and is named`() = runTest {
        val outcome = dispatcher.handle("s1", call(buildJsonObject { put("command", "ls"); put("shell", "zsh"); put("cwd", "/") }))

        val error = assertIs<DeviceToolOutcome.Error>(outcome)
        assertEquals(DeviceToolErrors.INVALID_ARGS, error.error)
        assertEquals("Unknown arguments: cwd, shell. Nothing ran.", error.detail)
        assertEquals(emptyList(), asked)
        assertEquals(emptyList(), ran)
    }

    @Test
    fun `an argument that is null was not given`() = runTest {
        val args = buildJsonObject { put("command", "ls"); put("timeout", JsonNull); put("working_dir", JsonNull) }

        assertIs<DeviceToolOutcome.Ok>(dispatcher.handle("s1", call(args, expires = now.plusSeconds(250))))

        assertEquals(listOf(CommandRequest("ls", "/Users/ana", Duration.ofSeconds(120))), ran)
    }

    @Test
    fun `a shell that does not start is told`() = runTest {
        result = CommandResult.NotStarted("no shell")

        assertEquals(DeviceToolOutcome.Error(DeviceToolErrors.START_FAILED, "no shell"), dispatcher.handle("s1", call()))
    }

    @Test
    fun `what would hide part of a command is shown`() {
        assertEquals("echo «a»\n\tls", visibleCommand("echo «a»\n\tls"))
        assertEquals("rm ⟨U+202E⟩txt.a⟨U+200B⟩⟨U+001B⟩[2K⟨U+000D⟩ls", visibleCommand("rm \u202Etxt.a\u200B\u001B[2K\rls"))
        // A tag character, outside the first plane, and an emoji, which is not hidden.
        assertEquals("a⟨U+E0041⟩😀", visibleCommand("a\uDB40\uDC41😀"))
    }

    @Test
    fun `what looks like a space, like nothing or like a sign of the shell is written out`() {
        // To the shell this is no comment: what follows would run.
        assertEquals("echo hi⟨U+00A0⟩# ; rm x", visibleCommand("echo hi\u00A0# ; rm x"))
        assertEquals("a⟨U+3000⟩b⟨U+2003⟩c", visibleCommand("a\u3000b\u2003c"))
        assertEquals("a⟨U+3164⟩⟨U+115F⟩⟨U+034F⟩⟨U+2800⟩⟨U+FE0F⟩", visibleCommand("a\u3164\u115F\u034F\u2800\uFE0F"))
        assertEquals("a⟨U+1D159⟩", visibleCommand("a\uD834\uDD59"))
        assertEquals("echo a ⟨U+FF03⟩ ⟨U+037E⟩ ls", visibleCommand("echo a \uFF03 \u037E ls"))
        assertEquals("echo \"¿Qué año? 1.º «…» 東京 😀\"", visibleCommand("echo \"¿Qué año? 1.º «…» 東京 😀\""))
    }

    @Test
    fun `the folder it really is is told before anybody is asked`() = runTest {
        val places = mutableListOf<String>()
        answer = { assertEquals(listOf("/Users/ana"), places); Confirmation.REJECTED }

        dispatcher.handle("s1", call(), places::add)

        assertEquals(1, asked.size)
    }

    @Test
    fun `a long reason for not starting is cut to what the server takes`() = runTest {
        result = CommandResult.NotStarted("x".repeat(5_000))

        assertEquals(500, assertIs<DeviceToolOutcome.Error>(dispatcher.handle("s1", call())).detail?.length)
    }
}
