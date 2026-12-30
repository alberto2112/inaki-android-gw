package dev.inaki.app.ui.agents

import dev.inaki.core.devicetools.AgentKey
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** What is sent as an avatar fits the server's 2 MiB cap and 1024 px bound (agent-avatar S10). */
class AvatarRulesTest {
    @Test fun `a big image shrinks to a long side of 1024 keeping its proportions`() {
        assertEquals(1024 to 768, AvatarLimits.fit(4000, 3000))
        assertEquals(768 to 1024, AvatarLimits.fit(3000, 4000))
        assertEquals(1024 to 1024, AvatarLimits.fit(5000, 5000))
    }

    @Test fun `a small image is never enlarged`() {
        assertEquals(300 to 200, AvatarLimits.fit(300, 200))
        assertEquals(1024 to 1024, AvatarLimits.fit(1024, 1024))
    }

    @Test fun `the best quality that fits is the one sent`() {
        val tried = mutableListOf<Int>()
        val bytes = AvatarLimits.best { quality -> tried += quality; ByteArray(if (quality > 65) AvatarLimits.MAX_BYTES + 1 else 10) }
        assertContentEquals(ByteArray(10), bytes)
        assertEquals(listOf(90, 80, 65), tried)
        assertNull(AvatarLimits.best { ByteArray(AvatarLimits.MAX_BYTES + 1) })
        assertNull(AvatarLimits.best { null })
    }

    @Test fun `the default color of an agent is always the same one of the palette`() {
        val color = defaultAvatarColor(AgentKey("srv-1", "atlas").avatarSeed)
        assertEquals(color, defaultAvatarColor("srv-1/atlas"))
        assertEquals(true, color in AVATAR_COLORS.indices)
    }
}
