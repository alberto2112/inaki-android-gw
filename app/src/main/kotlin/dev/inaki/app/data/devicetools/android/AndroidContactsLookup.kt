package dev.inaki.app.data.devicetools.android

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import dev.inaki.core.devicetools.ContactMatch
import dev.inaki.core.devicetools.ContactsLookup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Address-book match (S8): `PhoneLookup` normalises formats, so `+34 600 111 222` matches `600111222`. */
class AndroidContactsLookup(private val context: Context) : ContactsLookup {
    override suspend fun check(number: String): ContactMatch {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return ContactMatch.PERMISSION_DENIED
        }
        if (number.isBlank()) return ContactMatch.NOT_IN_CONTACTS
        return withContext(Dispatchers.IO) {
            try {
                val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
                val found = context.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup._ID), null, null, null)
                    ?.use { it.count > 0 } ?: false
                if (found) ContactMatch.IN_CONTACTS else ContactMatch.NOT_IN_CONTACTS
            } catch (_: SecurityException) {
                ContactMatch.PERMISSION_DENIED
            }
        }
    }
}
