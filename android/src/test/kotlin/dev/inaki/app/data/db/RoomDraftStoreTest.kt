package dev.inaki.app.data.db

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RoomDraftStoreTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), InakiDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    private val drafts = RoomDraftStore(db)

    @After
    fun tearDown() = db.close()

    @Test
    fun `each chat keeps its own draft and an empty text forgets it`() = runTest {
        val session = drafts.session("srv-1", "s1")
        val ephemeral = drafts.ephemeral("srv-1", "s1")

        session.write("sesión")
        ephemeral.write("efímero")
        assertEquals("sesión", session.read())
        assertEquals("efímero", ephemeral.read())
        assertEquals("", drafts.session("srv-2", "s1").read())

        session.write("")
        assertEquals("", session.read())
        assertEquals("efímero", ephemeral.read())
    }
}
