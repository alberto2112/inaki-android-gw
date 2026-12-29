package dev.inaki.app.data.devicetools.android

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.ContactsContract
import androidx.test.core.app.ApplicationProvider
import dev.inaki.core.devicetools.ContactMatch
import dev.inaki.core.devicetools.ContactSearchResult
import dev.inaki.core.devicetools.FoundContact
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/**
 * Stand-in for the contacts provider. Number lookups normalise like the platform does (digits
 * only, last 9) and match one contact. Name filters answer one row per phone, like
 * `Phone.CONTENT_FILTER_URI`, matching a word prefix of the name with case ignored.
 */
class FakeContactsProvider : ContentProvider() {
    override fun onCreate() = true
    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?): Cursor {
        if (uri.toString().startsWith(ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI.toString())) return phones(uri)
        val digits = Uri.decode(uri.lastPathSegment.orEmpty()).filter(Char::isDigit).takeLast(9)
        val cursor = MatrixCursor(arrayOf(ContactsContract.PhoneLookup._ID))
        if (digits == "600111222") cursor.addRow(arrayOf(1L))
        return cursor
    }
    private fun phones(uri: Uri): Cursor {
        val query = Uri.decode(uri.lastPathSegment.orEmpty()).lowercase()
        val cursor = MatrixCursor(
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER,
            ),
        )
        PHONES.filter { (_, name, _) -> name.lowercase().split(" ").any { it.startsWith(query) } }
            .forEach { (id, name, number) -> cursor.addRow(arrayOf<Any>(id, name, number)) }
        return cursor
    }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0

    private companion object {
        val PHONES = listOf(
            Triple(1L, "Isabelle Martin", "+34 600 111 222"),
            Triple(1L, "Isabelle Martin", "611 333 444"),
            Triple(2L, "Ana Isabelle Roux", "+33 6 12 34 56 78"),
            Triple(3L, "Isabel Ruiz", "622 000 111"),
        )
    }
}

/** S8 number matching, S12 permission, find-contact S1 name search. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AndroidContactsLookupTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()

    private fun lookup(): AndroidContactsLookup {
        Robolectric.buildContentProvider(FakeContactsProvider::class.java).create(ContactsContract.AUTHORITY)
        return AndroidContactsLookup(app)
    }

    @Test
    fun `a number in the address book matches whatever its format`() = runBlocking {
        shadowOf(app).grantPermissions(Manifest.permission.READ_CONTACTS)
        val l = lookup()
        assertEquals(ContactMatch.IN_CONTACTS, l.check("600111222"))
        assertEquals(ContactMatch.IN_CONTACTS, l.check("+34 600 111 222"))
    }

    @Test
    fun `an unknown number is not in contacts`() = runBlocking {
        shadowOf(app).grantPermissions(Manifest.permission.READ_CONTACTS)
        assertEquals(ContactMatch.NOT_IN_CONTACTS, lookup().check("+34 699 000 000"))
    }

    @Test
    fun `without READ_CONTACTS the answer is permission denied`() = runBlocking {
        shadowOf(app).denyPermissions(Manifest.permission.READ_CONTACTS)
        assertEquals(ContactMatch.PERMISSION_DENIED, lookup().check("600111222"))
    }

    @Test
    fun `a name search groups the numbers of each contact in the provider's order`() = runBlocking {
        shadowOf(app).grantPermissions(Manifest.permission.READ_CONTACTS)
        assertEquals(
            ContactSearchResult.Found(
                listOf(
                    FoundContact("Isabelle Martin", listOf("+34 600 111 222", "611 333 444")),
                    FoundContact("Ana Isabelle Roux", listOf("+33 6 12 34 56 78")),
                ),
            ),
            lookup().search("isabelle", 10),
        )
    }

    @Test
    fun `a name search stops at the limit and finds nothing for an unknown name`() = runBlocking {
        shadowOf(app).grantPermissions(Manifest.permission.READ_CONTACTS)
        val l = lookup()
        assertEquals(ContactSearchResult.Found(listOf(FoundContact("Isabelle Martin", listOf("+34 600 111 222", "611 333 444")))), l.search("isa", 1))
        assertEquals(ContactSearchResult.Found(emptyList()), l.search("zoe", 10))
    }

    @Test
    fun `a name search without READ_CONTACTS is permission denied`() = runBlocking {
        shadowOf(app).denyPermissions(Manifest.permission.READ_CONTACTS)
        assertEquals(ContactSearchResult.PermissionDenied, lookup().search("isabelle", 10))
    }
}
