package dev.inaki.app.ui.common

import android.content.res.Resources
import dev.inaki.app.R
import dev.inaki.core.devicetools.ListenedSession
import dev.inaki.core.devicetools.SmsRenewal
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** The day and time a subscription ends, in the person's language. */
internal fun Resources.moment(at: Instant): String =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
        .withLocale(configuration.locales[0])
        .format(at.atZone(ZoneId.systemDefault()))

/** What the renew option says under its name: until when it listens, or that it is over. */
internal fun Resources.listeningState(session: ListenedSession): String =
    if (session.active) getString(R.string.sms_listen_until, moment(session.subscription.until)) else getString(R.string.sms_listen_over)

/** What renewing came to (listen-sms S9). */
internal fun Resources.renewalText(session: ListenedSession, result: SmsRenewal): String = when (result) {
    is SmsRenewal.Until -> getString(R.string.sms_listen_renewed, session.subscription.label, moment(result.until))
    SmsRenewal.AlreadyListening -> getString(R.string.sms_listen_taken, session.subscription.label)
    SmsRenewal.NotAllowed -> getString(R.string.sms_listen_not_allowed, session.subscription.agentName)
}
