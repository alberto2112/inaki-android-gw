package dev.inaki.desktop

import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import dev.inaki.app.data.db.AgentAvatarDao
import dev.inaki.app.data.db.AgentAvatarEntity
import dev.inaki.app.data.db.AgentDao
import dev.inaki.app.data.db.AgentEntity
import dev.inaki.app.data.db.AutoPlayDao
import dev.inaki.app.data.db.AutoPlayEntity
import dev.inaki.app.data.db.DraftDao
import dev.inaki.app.data.db.DraftEntity
import dev.inaki.app.data.db.EPHEMERAL_DEVICES_MIGRATION
import dev.inaki.app.data.db.EphemeralDao
import dev.inaki.app.data.db.EphemeralEntity
import dev.inaki.app.data.db.EphemeralMessageEntity
import dev.inaki.app.data.db.FOLDER_SYNC_MIGRATION
import dev.inaki.app.data.db.FolderCopyEntity
import dev.inaki.app.data.db.FolderDao
import dev.inaki.app.data.db.FolderEntity
import dev.inaki.app.data.db.FolderItemEntity
import dev.inaki.app.data.db.InakiDaos
import dev.inaki.app.data.db.JournalDao
import dev.inaki.app.data.db.JournalEntity
import dev.inaki.app.data.db.OutboxDao
import dev.inaki.app.data.db.OutboxEntity
import dev.inaki.app.data.db.OutboxFileEntity
import dev.inaki.app.data.db.PendingFilingEntity
import dev.inaki.app.data.db.PendingFolderEntity
import dev.inaki.app.data.db.PendingRenameDao
import dev.inaki.app.data.db.PendingRenameEntity
import dev.inaki.app.data.db.PendingUnreadDao
import dev.inaki.app.data.db.PendingUnreadEntity
import dev.inaki.app.data.db.ReadMarkDao
import dev.inaki.app.data.db.ReadMarkEntity
import dev.inaki.app.data.db.ServerDao
import dev.inaki.app.data.db.ServerEntity
import dev.inaki.app.data.db.SessionDao
import dev.inaki.app.data.db.SessionEntity
import dev.inaki.app.data.db.SessionInstructionsDao
import dev.inaki.app.data.db.SessionInstructionsEntity
import dev.inaki.app.data.db.SessionMessageDao
import dev.inaki.app.data.db.SessionMessageEntity
import dev.inaki.app.data.db.SessionSyncEntity
import dev.inaki.app.data.db.SmsSubscriptionDao
import dev.inaki.app.data.db.SmsSubscriptionEntity
import dev.inaki.app.data.db.SmsTurnEntity
import dev.inaki.app.data.db.WaitingSmsEntity
import kotlinx.coroutines.Dispatchers
import java.io.File

/** The desktop's local database: the tables of the Android app, in a history of versions of its own. */
@Database(
    entities = [
        ServerEntity::class,
        AgentEntity::class,
        SessionEntity::class,
        EphemeralEntity::class,
        EphemeralMessageEntity::class,
        OutboxEntity::class,
        OutboxFileEntity::class,
        JournalEntity::class,
        SessionMessageEntity::class,
        DraftEntity::class,
        PendingRenameEntity::class,
        PendingUnreadEntity::class,
        SessionInstructionsEntity::class,
        AgentAvatarEntity::class,
        ReadMarkEntity::class,
        AutoPlayEntity::class,
        SessionSyncEntity::class,
        FolderEntity::class,
        FolderItemEntity::class,
        FolderCopyEntity::class,
        PendingFolderEntity::class,
        PendingFilingEntity::class,
        SmsSubscriptionEntity::class,
        WaitingSmsEntity::class,
        SmsTurnEntity::class,
    ],
    version = 3,
    exportSchema = true,
)
abstract class DesktopDatabase : RoomDatabase(), InakiDaos {
    abstract override fun serverDao(): ServerDao
    abstract override fun agentDao(): AgentDao
    abstract override fun sessionDao(): SessionDao
    abstract override fun ephemeralDao(): EphemeralDao
    abstract override fun outboxDao(): OutboxDao
    abstract override fun journalDao(): JournalDao
    abstract override fun sessionMessageDao(): SessionMessageDao
    abstract override fun draftDao(): DraftDao
    abstract override fun pendingRenameDao(): PendingRenameDao
    abstract override fun pendingUnreadDao(): PendingUnreadDao
    abstract override fun sessionInstructionsDao(): SessionInstructionsDao
    abstract override fun agentAvatarDao(): AgentAvatarDao
    abstract override fun readMarkDao(): ReadMarkDao
    abstract override fun autoPlayDao(): AutoPlayDao
    abstract override fun folderDao(): FolderDao
    abstract override fun smsSubscriptionDao(): SmsSubscriptionDao

    companion object {
        /** 1 → 2: the folders are the same on every device (folder-sync S6). Drops the ones of this computer alone. */
        private val FOLDER_SYNC = object : Migration(1, 2) {
            override fun migrate(connection: SQLiteConnection) = FOLDER_SYNC_MIGRATION.forEach(connection::execSQL)
        }

        /** 2 → 3: an ephemeral keeps the devices chosen in it (client-declared-tools S5). */
        private val ADD_EPHEMERAL_DEVICES = object : Migration(2, 3) {
            override fun migrate(connection: SQLiteConnection) = connection.execSQL(EPHEMERAL_DEVICES_MIGRATION)
        }

        /** Every schema step, oldest first: an installed database is migrated, never dropped. */
        private val MIGRATIONS = arrayOf<Migration>(FOLDER_SYNC, ADD_EPHEMERAL_DEVICES)

        /** Opens the database at [file], creating it the first time. Not encrypted by the app: it relies on the disk being so (FileVault). */
        fun open(file: File, driver: SQLiteDriver = BundledSQLiteDriver()): DesktopDatabase {
            file.absoluteFile.parentFile.mkdirs()
            return Room.databaseBuilder<DesktopDatabase>(file.absolutePath)
                .setDriver(SteadyDriver(driver))
                .addMigrations(*MIGRATIONS)
                .setQueryCoroutineContext(Dispatchers.IO)
                .build()
        }
    }
}
