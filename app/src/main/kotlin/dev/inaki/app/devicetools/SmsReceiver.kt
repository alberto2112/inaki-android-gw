package dev.inaki.app.devicetools

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Telephony
import android.telephony.PhoneNumberUtils
import android.util.Log
import androidx.core.content.ContextCompat
import dev.inaki.app.InakiApplication
import kotlinx.coroutines.launch

/**
 * Every SMS this phone receives (listen-sms S11), also with the app closed. One from a number no
 * agent listens to is let go at once: neither stored nor logged.
 */
class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val (from, text) = joined(
            Telephony.Sms.Intents.getMessagesFromIntent(intent).orEmpty().map { it.originatingAddress to it.messageBody },
        ) ?: return
        val app = context.applicationContext as? InakiApplication ?: return
        val pending = goAsync()
        app.appScope.launch {
            try {
                val graph = app.graph.await()
                if (graph.smsListening.receive(from, text)) graph.smsDelivery.kick()
            } catch (error: Exception) {
                Log.w("SmsReceiver", "An SMS could not be taken", error)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        /** The sender and the whole text of one SMS, which arrives in parts; null when it has no sender or no text. */
        internal fun joined(parts: List<Pair<String?, String?>>): Pair<String, String>? {
            val from = parts.firstNotNullOfOrNull { it.first?.takeIf(String::isNotBlank) } ?: return null
            val text = parts.joinToString("") { it.second.orEmpty() }
            return if (text.isBlank()) null else from to text
        }

        fun allowed(context: Context): Boolean =
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED

        /** `+34 600…` and `600…` are the same number; a sender with a name (a bank, a shop) is never one. */
        @Suppress("DEPRECATION")
        fun sameNumber(a: String, b: String): Boolean =
            listOf(a, b).none { number -> number.any(Char::isLetter) } && PhoneNumberUtils.compare(a, b)
    }
}
