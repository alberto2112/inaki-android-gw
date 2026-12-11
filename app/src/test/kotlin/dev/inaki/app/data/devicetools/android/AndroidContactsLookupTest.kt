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
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/** Stand-in for the contacts provider: normalises like the platform does (digits only, last 9) and matches one contact. */
class FakeContactsProvider : ContentProvider() {
    override fun onCreate() = true
    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?): Cursor {
        val digits = Uri.decode(uri.lastPathSegment.orEmpty()).filter(Char::isDigit).takeLast(9)
        val cursor = MatrixCursor(arrayOf(ContactsContract.PhoneLookup._ID))
        if (digits == "600111222") cursor.addRow(arrayOf(1L))
        return cursor
    }
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0
}

/** S8 number matching, S12 permission. */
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
}
