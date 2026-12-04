package dev.inaki.app.data.share

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.test.core.app.ApplicationProvider
import okio.Buffer
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SharedIntentsTest {
    /** A provider that describes its file but refuses to open it, like one whose grant is gone. */
    class Refusing : ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor =
            MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply { addRow(arrayOf<Any>("IMG_2041.jpg", 2_400_000L)) }
        override fun getType(uri: Uri) = "image/jpeg"
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor = throw SecurityException("no access")
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
    }

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val uri = Uri.parse("content://refusing/1")

    init {
        Robolectric.setupContentProvider(Refusing::class.java, "refusing")
    }

    /** RF-I6: the shared file's name, type and size come from its provider. */
    @Test
    fun `a shared file is described by its provider`() {
        val intent = Intent(Intent.ACTION_SEND).setType("image/*").putExtra(Intent.EXTRA_STREAM, uri).putExtra(Intent.EXTRA_TEXT, "mirá")

        val content = sharedContent(intent, context.contentResolver)!!

        assertEquals("mirá", content.text)
        assertEquals(listOf("IMG_2041.jpg"), content.files.map { it.name })
        assertEquals("image/jpeg", content.files.single().mime)
        assertEquals(2_400_000L, content.files.single().size)
    }

    @Test
    fun `an intent that is not a share is ignored`() {
        assertNull(sharedContent(Intent(Intent.ACTION_MAIN), context.contentResolver))
    }

    /** A file the app may no longer read fails the upload as an I/O error, instead of crashing the app. */
    @Test
    fun `a file that cannot be read fails the upload without crashing`() {
        val file = sharedContent(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uri), context.contentResolver)!!.files.single()

        assertFailsWith<IOException> { file.upload(context.contentResolver).body.writeTo(Buffer()) }
    }
}
