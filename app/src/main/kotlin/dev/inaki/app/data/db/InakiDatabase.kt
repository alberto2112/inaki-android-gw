package dev.inaki.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import dev.inaki.app.data.crypto.AesGcmCipher
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

@Database(
    entities = [ServerEntity::class, AgentEntity::class, SessionEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class InakiDatabase : RoomDatabase() {
    abstract fun serverDao(): ServerDao
    abstract fun agentDao(): AgentDao
    abstract fun sessionDao(): SessionDao

    companion object {
        const val FILE_NAME = "inaki.db"

        /** The [DatabaseKey] for this database: a new passphrase drops the old file first. */
        fun key(context: Context, keyFile: java.io.File, cipher: AesGcmCipher): DatabaseKey =
            DatabaseKey(keyFile, cipher) { context.deleteDatabase(FILE_NAME) }

        /**
         * The encrypted database (Room + SQLCipher, diseño §13.2), keyed by [key]. SQLCipher
         * clears the passphrase array it is given, so it gets a copy.
         */
        fun open(context: Context, key: DatabaseKey.Loaded): InakiDatabase {
            System.loadLibrary("sqlcipher")
            return Room.databaseBuilder(context, InakiDatabase::class.java, FILE_NAME)
                .openHelperFactory(SupportOpenHelperFactory(key.passphrase.copyOf()))
                .build()
        }
    }
}
