package dev.inaki.app.devicetools

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Telephony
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

        /**
         * `+34 600…`, `0034 600…` and `600…` are the same number; a sender with a name (a bank, a
         * shop) is never one. Stricter than PhoneNumberUtils, which takes a common ending as a
         * match: this also decides which SMS go out without asking (listen-sms S5).
         */
        fun sameNumber(a: String, b: String): Boolean {
            val (one, other) = listOf(a, b).map { Number.of(it) ?: return false }
            if (one.international == other.international) return one.digits == other.digits
            val (full, national) = if (one.international) one to other else other to one
            val local = national.digits.removePrefix("0")
            return local.length >= MIN_NATIONAL && full.digits.endsWith(local) && full.digits.length - local.length <= MAX_COUNTRY
        }

        private data class Number(val digits: String, val international: Boolean) {
            companion object {
                private val SHAPE = Regex("""\+?[0-9 ().\-/]+""")

                fun of(text: String): Number? {
                    val number = text.trim().takeIf { SHAPE.matches(it) } ?: return null
                    val digits = number.filter(Char::isDigit).ifEmpty { return null }
                    return when {
                        number.startsWith("+") -> Number(digits, true)
                        digits.startsWith("00") -> Number(digits.drop(2), true)
                        else -> Number(digits, false)
                    }
                }
            }
        }

        /** Digits of a country's code, at most, and of a number inside it, at least. */
        private const val MAX_COUNTRY = 3
        private const val MIN_NATIONAL = 7
    }
}
