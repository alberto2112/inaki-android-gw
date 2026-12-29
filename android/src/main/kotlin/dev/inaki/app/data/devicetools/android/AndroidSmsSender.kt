package dev.inaki.app.data.devicetools.android

import android.Manifest
import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import dev.inaki.core.devicetools.SmsPartCounter
import dev.inaki.core.devicetools.SmsSendResult
import dev.inaki.core.devicetools.SmsSender
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/** `send_sms` (S5): multipart send; SENT only if every part reports RESULT_OK within [sentTimeoutMs] (S12 for permissions). */
class AndroidSmsSender(
    private val context: Context,
    private val sentTimeoutMs: Long = 60_000,
    private val smsManager: () -> SmsManager = { defaultSmsManager(context) },
    // Seam for tests: Robolectric has no SMS service behind divideMessage.
    private val divide: (SmsManager, String) -> List<String> = { manager, text -> manager.divideMessage(text) },
) : SmsSender, SmsPartCounter {
    /** One when the phone cannot tell (no SMS service): the send itself then says what is wrong. */
    override fun count(text: String): Int = try {
        divide(smsManager(), text).size
    } catch (_: RuntimeException) {
        1
    }

    override suspend fun send(number: String, text: String): SmsSendResult {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            return SmsSendResult.PERMISSION_DENIED
        }
        val action = "${context.packageName}.devicetools.SMS_SENT.${UUID.randomUUID()}"
        var receiver: BroadcastReceiver? = null
        return try {
            val manager = smsManager()
            val parts = ArrayList(divide(manager, text))
            val tracker = SmsPartTracker(parts.size)
            receiver = object : BroadcastReceiver() {
                override fun onReceive(c: Context, intent: Intent) {
                    tracker.onPartResult(intent.getIntExtra(EXTRA_PART, -1), resultCode)
                }
            }
            ContextCompat.registerReceiver(context, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
            val sent = ArrayList<PendingIntent>(parts.size)
            parts.indices.forEach { i ->
                val intent = Intent(action).setPackage(context.packageName).putExtra(EXTRA_PART, i)
                sent += PendingIntent.getBroadcast(context, nextRequestCode.getAndIncrement(), intent, PendingIntent.FLAG_IMMUTABLE)
            }
            manager.sendMultipartTextMessage(number, null, parts, sent, null)
            val ok = withTimeoutOrNull(sentTimeoutMs) { tracker.await() }
            if (ok == true) SmsSendResult.SENT else SmsSendResult.FAILED
        } catch (_: SecurityException) {
            SmsSendResult.PERMISSION_DENIED
        } catch (_: RuntimeException) {
            SmsSendResult.FAILED
        } finally {
            receiver?.let { runCatching { context.unregisterReceiver(it) } }
        }
    }

    companion object {
        const val EXTRA_PART = "part"
        private val nextRequestCode = AtomicInteger(0x5000)

        private fun defaultSmsManager(context: Context): SmsManager =
            if (Build.VERSION.SDK_INT >= 31) {
                context.getSystemService(SmsManager::class.java)
            } else {
                @Suppress("DEPRECATION")
                SmsManager.getDefault()
            }
    }
}

/** Counts the sent reports of a multipart SMS: true when every part is OK, false at the first failure. */
internal class SmsPartTracker(private val parts: Int) {
    private val seen = HashSet<Int>()
    private val outcome = CompletableDeferred<Boolean>()

    @Synchronized
    fun onPartResult(index: Int, resultCode: Int) {
        if (outcome.isCompleted) return
        if (resultCode != Activity.RESULT_OK) {
            outcome.complete(false)
            return
        }
        if (index in 0 until parts) seen += index
        if (seen.size == parts) outcome.complete(true)
    }

    suspend fun await(): Boolean = outcome.await()
}
