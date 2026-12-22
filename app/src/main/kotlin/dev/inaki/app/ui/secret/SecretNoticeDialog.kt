package dev.inaki.app.ui.secret

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.inaki.app.R

/** Shows each token over any screen until the person closes it. Never compose it while the app is locked. */
@Composable
fun SecretNoticeHost(notices: SecretNotices) {
    val pending by notices.pending.collectAsStateWithLifecycle()
    val context = LocalContext.current
    pending.firstOrNull()?.let { notice ->
        AlertDialog(
            onDismissRequest = { notices.close(notice) },
            // The token cannot be seen again: a stray tap or BACK must not lose it.
            properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
            title = { Text(stringResource(R.string.secret_notice_title)) },
            text = {
                SelectionContainer(Modifier.verticalScroll(rememberScrollState())) {
                    Text(notice.text + "\n\n" + stringResource(R.string.secret_notice_once))
                }
            },
            confirmButton = {
                TextButton(onClick = { notices.close(notice) }) { Text(stringResource(R.string.chat_image_close)) }
            },
            dismissButton = {
                TextButton(onClick = { context.copySecret(notice.text) }) { Text(stringResource(R.string.chat_copy)) }
            },
        )
    }
}

/** Copies [text] marked as sensitive, so the system does not preview it (Android 13 and later). */
private fun Context.copySecret(text: String) {
    val clip = ClipData.newPlainText("Inaki", text)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    }
    getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
}
