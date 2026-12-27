package dev.inaki.app.data.devicetools.android

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Phone
import androidx.core.content.ContextCompat
import dev.inaki.core.devicetools.ContactMatch
import dev.inaki.core.devicetools.ContactNames
import dev.inaki.core.devicetools.ContactSearchResult
import dev.inaki.core.devicetools.ContactsDirectory
import dev.inaki.core.devicetools.ContactsLookup
import dev.inaki.core.devicetools.FoundContact
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Address-book match (S8): `PhoneLookup` normalises formats, so `+34 600 111 222` matches `600111222`.
 * Name search (find-contact S1): `Phone.CONTENT_FILTER_URI` matches names the way the Contacts
 * app does (case and accents ignored, prefix of any word) and answers one row per phone.
 */
class AndroidContactsLookup(private val context: Context) : ContactsLookup, ContactsDirectory, ContactNames {
    override suspend fun check(number: String): ContactMatch {
        if (!granted()) return ContactMatch.PERMISSION_DENIED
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

    override suspend fun nameOf(number: String): String? {
        if (!granted() || number.isBlank()) return null
        return withContext(Dispatchers.IO) {
            try {
                val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
                context.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)
                    ?.use { rows -> if (rows.moveToFirst()) rows.getString(0)?.takeIf { it.isNotBlank() } else null }
            } catch (_: SecurityException) {
                null
            }
        }
    }

    override suspend fun search(query: String, limit: Int): ContactSearchResult {
        if (!granted()) return ContactSearchResult.PermissionDenied
        if (query.isBlank() || limit <= 0) return ContactSearchResult.Found(emptyList())
        return withContext(Dispatchers.IO) {
            try {
                val uri = Uri.withAppendedPath(Phone.CONTENT_FILTER_URI, Uri.encode(query))
                val projection = arrayOf(Phone.CONTACT_ID, Phone.DISPLAY_NAME, Phone.NUMBER)
                val byContact = LinkedHashMap<Long, Pair<String, MutableList<String>>>()
                context.contentResolver.query(uri, projection, null, null, "${Phone.DISPLAY_NAME} ASC")?.use { rows ->
                    while (rows.moveToNext()) {
                        val id = rows.getLong(0)
                        val number = rows.getString(2)?.takeIf { it.isNotBlank() } ?: continue
                        if (id !in byContact && byContact.size == limit) continue
                        byContact.getOrPut(id) { (rows.getString(1).orEmpty()) to mutableListOf() }.second += number
                    }
                }
                ContactSearchResult.Found(byContact.values.map { (name, numbers) -> FoundContact(name, numbers) })
            } catch (_: SecurityException) {
                ContactSearchResult.PermissionDenied
            }
        }
    }

    private fun granted(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
}
