package dev.inaki.app.devicetools

import android.content.res.Resources
import androidx.annotation.StringRes
import dev.inaki.app.R
import dev.inaki.core.devicetools.CameraSide
import dev.inaki.core.devicetools.CaptureConfirmationRequest
import dev.inaki.core.devicetools.CommandConfirmationRequest
import dev.inaki.core.devicetools.DeviceConfirmationRequest
import dev.inaki.core.devicetools.ListenSmsConfirmationRequest
import dev.inaki.core.devicetools.ScreenConfirmationRequest
import dev.inaki.core.devicetools.SmsConfirmationRequest

// What the sheet and the notification both say about a confirmation (S9, capture-tools S4).

@get:StringRes
internal val DeviceConfirmationRequest.titleRes: Int
    get() = when (this) {
        is SmsConfirmationRequest -> R.string.sms_confirm_title
        is CaptureConfirmationRequest -> if (camera == null) R.string.screenshot_confirm_title else R.string.photo_confirm_title
        is ListenSmsConfirmationRequest -> R.string.sms_listen_confirm_title
        is CommandConfirmationRequest, is ScreenConfirmationRequest -> notOnAPhone()
    }

@get:StringRes
internal val DeviceConfirmationRequest.allowRes: Int
    get() = when (this) {
        is SmsConfirmationRequest -> R.string.sms_confirm_send
        is CaptureConfirmationRequest, is ListenSmsConfirmationRequest -> R.string.capture_confirm_allow
        is CommandConfirmationRequest, is ScreenConfirmationRequest -> notOnAPhone()
    }

@get:StringRes
internal val CaptureConfirmationRequest.detailRes: Int
    get() = when (camera) {
        CameraSide.BACK -> R.string.photo_confirm_back
        CameraSide.FRONT -> R.string.photo_confirm_front
        null -> R.string.screenshot_confirm_detail
    }

/** The dispatcher of the phone refuses commands before asking (desktop-tools S11). */
internal fun notOnAPhone(): Nothing = error("A phone does not run commands")

/** Who is listened to: the contact's name with its number, or the number alone. */
internal val ListenSmsConfirmationRequest.who: String
    get() = name?.let { "$it ($number)" } ?: number

/** How long a subscription lasts: whole days from two on, hours otherwise. */
internal fun Resources.listenDuration(hours: Int): String =
    if (hours >= 48 && hours % 24 == 0) getString(R.string.sms_listen_days, hours / 24) else getString(R.string.sms_listen_hours, hours)
