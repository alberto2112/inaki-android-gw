package dev.inaki.app.playback

import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.CommandButton
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** S8: the notification plays, pauses and skips 5 seconds; the service only plays files of the media cache. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PlaybackSessionTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `the notification controller can only play, pause and skip 5 seconds`() {
        val commands = NOTIFICATION_PLAYER_COMMANDS

        assertTrue(commands.contains(Player.COMMAND_PLAY_PAUSE))
        // What a notification needs to draw itself.
        assertTrue(commands.contains(Player.COMMAND_GET_CURRENT_MEDIA_ITEM))
        assertTrue(commands.contains(Player.COMMAND_GET_METADATA))
        assertTrue(commands.contains(Player.COMMAND_SEEK_BACK))
        assertTrue(commands.contains(Player.COMMAND_SEEK_FORWARD))
        // No previous / next, and no scrubbing.
        assertFalse(commands.contains(Player.COMMAND_SEEK_TO_NEXT))
        assertFalse(commands.contains(Player.COMMAND_SEEK_TO_PREVIOUS))
        assertFalse(commands.contains(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM))
        assertFalse(commands.contains(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM))
        assertFalse(commands.contains(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))
        assertFalse(commands.contains(Player.COMMAND_STOP))
    }

    @Test
    fun `what the mini player shows of a track is read back from its item`() {
        val chat = ChatTarget("srv", "s1", "Lisbon")
        val track = AudioTrack(
            id = "srv/s1/file:f1", file = File(folder.root, "f1.m4a"), title = "f1.m4a", subtitle = "Ana", chat = chat,
            pin = dev.inaki.app.data.media.MediaPin {}, speech = true, messageId = 42,
        )

        assertEquals(TrackInfo("f1.m4a", "Ana", chat, voice = true, messageId = 42), track.toMediaItem().trackInfo())
        // As part of a cascade it still knows its message.
        assertEquals(42L, track.inCascade().toMediaItem().trackInfo()?.messageId)
    }

    @Test
    fun `a track of no known message says so and a foreign item has no info`() {
        assertNull(track(cascade = false).toMediaItem().trackInfo()?.messageId)
        assertNull(MediaItem.Builder().setMediaId("x").build().trackInfo())
    }

    private fun track(cascade: Boolean) = AudioTrack(
        id = "srv/s1/file:f1",
        file = File(folder.root, "f1.m4a"),
        title = "f1.m4a",
        subtitle = null,
        chat = ChatTarget("srv", "s1", null),
        pin = dev.inaki.app.data.media.MediaPin {},
        cascade = cascade,
    )

    @Test
    fun `in a cascade the notification also skips to the previous and the next audio`() {
        val commands = notificationCommandsFor(track(cascade = true).toMediaItem(), hasNext = true)

        assertTrue(commands.contains(Player.COMMAND_PLAY_PAUSE))
        assertTrue(commands.contains(Player.COMMAND_GET_CURRENT_MEDIA_ITEM))
        assertTrue(commands.contains(Player.COMMAND_SEEK_TO_NEXT))
        assertTrue(commands.contains(Player.COMMAND_SEEK_TO_PREVIOUS))
        assertTrue(commands.contains(Player.COMMAND_SEEK_BACK))
        assertFalse(commands.contains(Player.COMMAND_STOP))
    }

    /** Correction N2: next only when there is one to skip to, so a cascade that ended early loses it. */
    @Test
    fun `in a cascade with nothing queued after the current one the notification has no next`() {
        val commands = notificationCommandsFor(track(cascade = true).toMediaItem(), hasNext = false)

        assertTrue(commands.contains(Player.COMMAND_SEEK_TO_PREVIOUS))
        assertFalse(commands.contains(Player.COMMAND_SEEK_TO_NEXT))
    }

    @Test
    fun `without a cascade the notification has no previous or next`() {
        assertEquals(NOTIFICATION_PLAYER_COMMANDS, notificationCommandsFor(track(cascade = false).toMediaItem(), hasNext = true))
        assertEquals(NOTIFICATION_PLAYER_COMMANDS, notificationCommandsFor(null, hasNext = false))
    }

    private fun buttons(cascade: Boolean, hasNext: Boolean) =
        notificationButtonsFor(track(cascade).toMediaItem(), hasNext) { "label $it" }
            .map { it.sessionCommand?.customAction to it.slots.get(0) }

    private val back = NotificationAction.SEEK_BACK.id to CommandButton.SLOT_BACK
    private val forward = NotificationAction.SEEK_FORWARD.id to CommandButton.SLOT_FORWARD

    @Test
    fun `without a cascade the notification buttons are back and forward 5 seconds`() {
        assertEquals(listOf(back, forward), buttons(cascade = false, hasNext = true))
    }

    @Test
    fun `in a cascade previous and next sit behind the 5 second buttons`() {
        val previous = NotificationAction.PREVIOUS.id to CommandButton.SLOT_BACK_SECONDARY
        val next = NotificationAction.NEXT.id to CommandButton.SLOT_FORWARD_SECONDARY

        assertEquals(listOf(back, forward, previous, next), buttons(cascade = true, hasNext = true))
        assertEquals(listOf(back, forward, previous), buttons(cascade = true, hasNext = false))
    }

    /** Media3 keeps one button for back, one for forward and the overflow ones: any other is dropped. */
    @Test
    fun `Media3 hands all the cascade buttons to the system`() {
        val buttons = notificationButtonsFor(track(cascade = true).toMediaItem(), hasNext = true) { "label $it" }
        val layout = CommandButton::class.java.getDeclaredMethod(
            "getCustomLayoutFromMediaButtonPreferences",
            List::class.java, Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType, Int::class.javaPrimitiveType,
        ).apply { isAccessible = true }.invoke(null, buttons, true, true, 0) as List<*>

        assertEquals(NotificationAction.entries.map { it.id }, layout.map { (it as CommandButton).sessionCommand?.customAction })
    }

    @Test
    fun `each notification button runs its player command`() {
        assertEquals(
            listOf(Player.COMMAND_SEEK_BACK, Player.COMMAND_SEEK_FORWARD, Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_NEXT),
            NotificationAction.entries.map { notificationActionOf(it.id)?.playerCommand },
        )
        assertNull(notificationActionOf("other"))
    }

    /** Correction B1: a cascade's track that ends waits loaded for the next one, which the app may still be downloading. */
    @Test
    fun `a track that ends is unloaded unless it is part of a cascade`() {
        assertTrue(unloadsWhenEnded(track(cascade = false).toMediaItem()))
        assertTrue(unloadsWhenEnded(null))
        assertFalse(unloadsWhenEnded(track(cascade = true).toMediaItem()))
    }

    private fun cacheFile(name: String): File = File(folder.root, "media/srv/f1/$name").apply {
        parentFile!!.mkdirs()
        writeText("x")
    }

    private fun itemFor(file: File, id: String = "srv/s1/file:f1") = MediaItem.Builder()
        .setMediaId(id)
        .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(android.net.Uri.fromFile(file)).build())
        .build()

    @Test
    fun `a file in the media cache becomes a playable item`() {
        val root = File(folder.root, "media")

        val resolved = resolvePlayable(itemFor(cacheFile("voz.m4a")), root)

        assertNotNull(resolved)
        assertEquals("srv/s1/file:f1", resolved.mediaId)
        // Resolved to its canonical path: what is checked is what is played.
        assertEquals(android.net.Uri.fromFile(File(root, "srv/f1/voz.m4a").canonicalFile), resolved.localConfiguration!!.uri)
    }

    @Test
    fun `a file outside the media cache is refused`() {
        val outside = File(folder.root, "secret.txt").apply { writeText("x") }

        assertNull(resolvePlayable(itemFor(outside), File(folder.root, "media")))
    }

    @Test
    fun `a path that climbs out of the media cache is refused`() {
        val root = File(folder.root, "media").apply { mkdirs() }
        File(folder.root, "secret.txt").writeText("x")
        val sneaky = File(root, "../secret.txt")

        assertNull(resolvePlayable(itemFor(sneaky), root))
    }

    @Test
    fun `a network address is refused`() {
        val item = MediaItem.Builder().setMediaId("x")
            .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(android.net.Uri.parse("https://evil.example/a.mp3")).build())
            .build()

        assertNull(resolvePlayable(item, File(folder.root, "media")))
    }

    @Test
    fun `an item without an address is refused`() {
        assertNull(resolvePlayable(MediaItem.Builder().setMediaId("x").build(), File(folder.root, "media")))
    }

    @Test
    fun `the chat to open is read back from the item's metadata`() {
        val file = cacheFile("a.mp3")
        val track = AudioTrack(
            id = "srv/s1/file:f1",
            file = file,
            title = "a.mp3",
            subtitle = "Asturias",
            chat = ChatTarget("srv", "s1", "Asturias"),
            pin = dev.inaki.app.data.media.MediaPin {},
        )

        val item = track.toMediaItem()

        assertEquals("a.mp3", item.mediaMetadata.title)
        assertEquals("Asturias", item.mediaMetadata.artist)
        assertEquals(ChatTarget("srv", "s1", "Asturias"), item.chatTarget())
        assertEquals(track.id, item.mediaId)
    }

    @Test
    fun `an item without chat metadata has no chat to open`() {
        assertNull(MediaItem.Builder().setMediaId("x").build().chatTarget())
        val partial = MediaItem.Builder().setMediaMetadata(
            MediaMetadata.Builder().setExtras(Bundle().apply { putString("server_id", "srv") }).build(),
        ).build()
        assertNull(partial.chatTarget())
    }

    private fun trackOf(speech: Boolean? = null) = AudioTrack(
        id = "srv/s1/m1",
        file = cacheFile("v.m4a"),
        title = "v.m4a",
        subtitle = null,
        chat = ChatTarget("srv", "s1", null),
        pin = dev.inaki.app.data.media.MediaPin {},
        speech = speech ?: false,
    )

    /** Voice notes are speech to the system (it ducks and pauses differently than for music); other audio is music. */
    @Test
    fun `a voice note is played as speech and other audio as music`() {
        assertEquals(androidx.media3.common.C.AUDIO_CONTENT_TYPE_SPEECH, audioContentTypeOf(trackOf(speech = true).toMediaItem()))
        assertEquals(androidx.media3.common.C.AUDIO_CONTENT_TYPE_MUSIC, audioContentTypeOf(trackOf(speech = false).toMediaItem()))
    }

    @Test
    fun `an item that says nothing is played as music`() {
        assertEquals(androidx.media3.common.C.AUDIO_CONTENT_TYPE_MUSIC, audioContentTypeOf(MediaItem.Builder().setMediaId("x").build()))
    }
}
