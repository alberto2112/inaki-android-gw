package dev.inaki.app.notifications

import dev.inaki.core.devicetools.AgentKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NotificationSoundsTest {
    private val bell = NotificationSound.Tone("content://media/internal/audio/media/12")
    private val chime = NotificationSound.Tone("content://media/internal/audio/media/34")
    private val dev = AgentKey("s1", "dev")

    @Test
    fun `an agent without its own sound uses the global one`() {
        val sounds = NotificationSounds(global = bell)
        assertEquals(bell, sounds.soundFor("s1", "dev"))
        assertEquals(bell, sounds.soundFor("s1", null))
    }

    @Test
    fun `an agent's own sound wins over the global one, only for that agent of that server`() {
        val sounds = NotificationSounds(global = bell, agents = mapOf(dev to NotificationSound.Silent))
        assertEquals(NotificationSound.Silent, sounds.soundFor("s1", "dev"))
        assertEquals(bell, sounds.soundFor("s2", "dev"))
        assertEquals(bell, sounds.soundFor("s1", "ops"))
    }

    @Test
    fun `the system default keeps the existing messages channel`() {
        assertEquals("messages", NotificationSounds.channelIdFor(NotificationSound.SystemDefault))
        assertEquals("messages_silent", NotificationSounds.channelIdFor(NotificationSound.Silent))
    }

    @Test
    fun `each tone gets its own stable channel`() {
        val id = NotificationSounds.channelIdFor(bell)
        assertTrue(id.startsWith("messages_tone_"))
        assertEquals(id, NotificationSounds.channelIdFor(NotificationSound.Tone(bell.uri)))
        assertNotEquals(id, NotificationSounds.channelIdFor(chime))
    }

    @Test
    fun `the channels in use are the global one and every agent's`() {
        val sounds = NotificationSounds(global = bell, agents = mapOf(dev to chime, AgentKey("s1", "ops") to chime))
        assertEquals(
            setOf(NotificationSounds.channelIdFor(bell), NotificationSounds.channelIdFor(chime)),
            sounds.channelsInUse,
        )
    }

    @Test
    fun `sounds encode and decode`() {
        listOf(NotificationSound.SystemDefault, NotificationSound.Silent, bell).forEach {
            assertEquals(it, NotificationSound.decode(it.encode()))
        }
        assertNull(NotificationSound.decode("nonsense"))
        assertNull(NotificationSound.decode("tone:"))
    }

    @Test
    fun `the picker's answer maps to silence, the system default or that tone`() {
        val default = "content://settings/system/notification_sound"
        assertEquals(NotificationSound.Silent, NotificationSound.fromPicked(null, default))
        assertEquals(NotificationSound.SystemDefault, NotificationSound.fromPicked(default, default))
        assertEquals(bell, NotificationSound.fromPicked(bell.uri, default))
    }
}
