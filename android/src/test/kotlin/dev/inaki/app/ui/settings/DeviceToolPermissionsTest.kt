package dev.inaki.app.ui.settings

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DeviceToolPermissionsTest {
    private val notif = "android.permission.POST_NOTIFICATIONS"
    private val fine = "android.permission.ACCESS_FINE_LOCATION"
    private val coarse = "android.permission.ACCESS_COARSE_LOCATION"
    private val bg = "android.permission.ACCESS_BACKGROUND_LOCATION"
    private val sms = "android.permission.SEND_SMS"
    private val contacts = "android.permission.READ_CONTACTS"
    private val off = PermissionState()

    private fun perms(sdk: Int = 34) = DeviceToolPermissions(sdk)

    @Test fun `notify asks POST_NOTIFICATIONS on API 33 and later`() {
        assertEquals(listOf(listOf(notif)), perms(33).plan(DeviceToolSwitch.NOTIFY, off))
    }

    @Test fun `notify needs no permission before API 33`() {
        assertEquals(emptyList(), perms(32).plan(DeviceToolSwitch.NOTIFY, off))
    }

    @Test fun `location asks fine and coarse together`() {
        assertEquals(listOf(listOf(fine, coarse)), perms().plan(DeviceToolSwitch.GET_LOCATION, off))
    }

    @Test fun `sms asks SEND_SMS and READ_CONTACTS`() {
        assertEquals(listOf(listOf(sms, contacts)), perms().plan(DeviceToolSwitch.SEND_SMS, off))
    }

    @Test fun `background asks notifications only when location is off`() {
        assertEquals(listOf(listOf(notif)), perms().plan(DeviceToolSwitch.BACKGROUND, off))
    }

    @Test fun `background with location on asks background location as a separate step after the first`() {
        val plan = perms().plan(DeviceToolSwitch.BACKGROUND, off.copy(locationUsed = true))
        assertEquals(listOf(listOf(notif), listOf(bg)), plan)
    }

    @Test fun `background with location on before API 33 asks only background location`() {
        assertEquals(listOf(listOf(bg)), perms(31).plan(DeviceToolSwitch.BACKGROUND, off.copy(locationUsed = true)))
    }

    @Test fun `refusing notify keeps it off`() {
        assertFalse(perms().outcome(DeviceToolSwitch.NOTIFY, off, emptySet()).enable)
        assertTrue(perms().outcome(DeviceToolSwitch.NOTIFY, off, setOf(notif)).enable)
    }

    @Test fun `location turns on with either precision but stays off with none`() {
        assertTrue(perms().outcome(DeviceToolSwitch.GET_LOCATION, off, setOf(coarse)).enable)
        assertTrue(perms().outcome(DeviceToolSwitch.GET_LOCATION, off, setOf(fine, coarse)).enable)
        assertFalse(perms().outcome(DeviceToolSwitch.GET_LOCATION, off, emptySet()).enable)
    }

    @Test fun `sms needs both permissions`() {
        assertTrue(perms().outcome(DeviceToolSwitch.SEND_SMS, off, setOf(sms, contacts)).enable)
        assertFalse(perms().outcome(DeviceToolSwitch.SEND_SMS, off, setOf(sms)).enable)
        assertFalse(perms().outcome(DeviceToolSwitch.SEND_SMS, off, setOf(contacts)).enable)
    }

    @Test fun `refusing background location keeps background on with the location note`() {
        val outcome = perms().outcome(DeviceToolSwitch.BACKGROUND, off.copy(locationUsed = true), setOf(notif))
        assertTrue(outcome.enable)
        assertTrue(outcome.locationNote)
    }

    @Test fun `granting background location leaves no note`() {
        val outcome = perms().outcome(DeviceToolSwitch.BACKGROUND, off.copy(locationUsed = true), setOf(notif, bg))
        assertTrue(outcome.enable)
        assertFalse(outcome.locationNote)
    }

    @Test fun `refusing the notification permission keeps background off`() {
        assertFalse(perms().outcome(DeviceToolSwitch.BACKGROUND, off, emptySet()).enable)
    }

    @Test fun `background without location has no note`() {
        assertFalse(perms().outcome(DeviceToolSwitch.BACKGROUND, off, setOf(notif)).locationNote)
    }

    @Test fun `location turned on while background is on asks background location as a separate step after the foreground one`() {
        val plan = perms().plan(DeviceToolSwitch.GET_LOCATION, off.copy(background = true))
        assertEquals(listOf(listOf(fine, coarse), listOf(bg)), plan)
    }

    @Test fun `location while background is on enables on foreground alone and notes the missing background grant`() {
        val settings = off.copy(background = true)
        val refused = perms().outcome(DeviceToolSwitch.GET_LOCATION, settings, setOf(fine))
        assertTrue(refused.enable)
        assertTrue(refused.locationNote)
        val granted = perms().outcome(DeviceToolSwitch.GET_LOCATION, settings, setOf(fine, bg))
        assertTrue(granted.enable)
        assertFalse(granted.locationNote)
    }

    @Test fun `location while background is off has no note`() {
        assertFalse(perms().outcome(DeviceToolSwitch.GET_LOCATION, off, setOf(fine)).locationNote)
    }

    @Test fun `location refused while background is on stays off without a note`() {
        val outcome = perms().outcome(DeviceToolSwitch.GET_LOCATION, off.copy(background = true), emptySet())
        assertFalse(outcome.enable)
        assertFalse(outcome.locationNote)
    }

    @Test fun `find_contact asks READ_CONTACTS alone and needs it to turn on`() {
        assertEquals(listOf(listOf(contacts)), perms().plan(DeviceToolSwitch.FIND_CONTACT, off))
        assertTrue(perms().outcome(DeviceToolSwitch.FIND_CONTACT, off, setOf(contacts)).enable)
        assertFalse(perms().outcome(DeviceToolSwitch.FIND_CONTACT, off, emptySet()).enable)
    }

    @Test fun `photos ask CAMERA and stay off without it`() {
        val camera = "android.permission.CAMERA"
        assertEquals(listOf(listOf(camera)), perms().plan(DeviceToolSwitch.TAKE_PHOTO, off))
        assertFalse(perms().outcome(DeviceToolSwitch.TAKE_PHOTO, off, emptySet()).enable)
        assertTrue(perms().outcome(DeviceToolSwitch.TAKE_PHOTO, off, setOf(camera)).enable)
    }

    @Test fun `screenshots ask no permission`() {
        assertEquals(emptyList(), perms().plan(DeviceToolSwitch.TAKE_SCREENSHOT, off))
        assertTrue(perms().outcome(DeviceToolSwitch.TAKE_SCREENSHOT, off, emptySet()).enable)
    }

    @Test fun `listening to SMS asks RECEIVE_SMS and READ_CONTACTS, and needs both`() {
        val receive = "android.permission.RECEIVE_SMS"
        assertEquals(listOf(listOf(receive, contacts)), perms().plan(DeviceToolSwitch.LISTEN_SMS, off))
        assertTrue(perms().outcome(DeviceToolSwitch.LISTEN_SMS, off, setOf(receive, contacts)).enable)
        assertFalse(perms().outcome(DeviceToolSwitch.LISTEN_SMS, off, setOf(receive)).enable)
        assertFalse(perms().outcome(DeviceToolSwitch.LISTEN_SMS, off, setOf(contacts)).enable)
    }
}
