package dev.inaki.app.ui.artifact

import android.net.Uri
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** artifacts-iart: a file from another app is opened only through `content://`, never a path of ours. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ArtifactUriTest {
    @Test
    fun `a content uri from another app is opened`() {
        assertTrue(isOpenableArtifactUri(Uri.parse("content://org.telegram.messenger.provider/media/grafico.iart")))
        assertTrue(isOpenableArtifactUri(Uri.parse("CONTENT://com.android.externalstorage.documents/document/1")))
    }

    @Test
    fun `file and other schemes are refused, so the app's private files cannot be read for another app`() {
        assertFalse(isOpenableArtifactUri(Uri.parse("file:///data/data/dev.inaki.app/databases/inaki.db")))
        assertFalse(isOpenableArtifactUri(Uri.parse("/data/data/dev.inaki.app/shared_prefs/x.xml")))
        assertFalse(isOpenableArtifactUri(Uri.parse("https://example.com/grafico.iart")))
        assertFalse(isOpenableArtifactUri(Uri.parse("android.resource://dev.inaki.app/raw/x")))
    }
}
