package dev.inaki.app.devicetools

import androidx.annotation.StringRes
import dev.inaki.app.R
import dev.inaki.core.devicetools.CameraSide
import dev.inaki.core.devicetools.CaptureConfirmationRequest
import dev.inaki.core.devicetools.DeviceConfirmationRequest
import dev.inaki.core.devicetools.SmsConfirmationRequest

// What the sheet and the notification both say about a confirmation (S9, capture-tools S4).

@get:StringRes
internal val DeviceConfirmationRequest.titleRes: Int
    get() = when (this) {
        is SmsConfirmationRequest -> R.string.sms_confirm_title
        is CaptureConfirmationRequest -> if (camera == null) R.string.screenshot_confirm_title else R.string.photo_confirm_title
    }

@get:StringRes
internal val DeviceConfirmationRequest.allowRes: Int
    get() = when (this) {
        is SmsConfirmationRequest -> R.string.sms_confirm_send
        is CaptureConfirmationRequest -> R.string.capture_confirm_allow
    }

@get:StringRes
internal val CaptureConfirmationRequest.detailRes: Int
    get() = when (camera) {
        CameraSide.BACK -> R.string.photo_confirm_back
        CameraSide.FRONT -> R.string.photo_confirm_front
        null -> R.string.screenshot_confirm_detail
    }
