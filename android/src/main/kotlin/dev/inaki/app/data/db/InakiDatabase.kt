package dev.inaki.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import dev.inaki.app.data.crypto.AesGcmCipher
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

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
    version = 23,
    exportSchema = true,
)
abstract class InakiDatabase : RoomDatabase(), InakiDaos {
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
        const val FILE_NAME = "inaki.db"

        /** 1 → 2: ephemeral sessions and their history (T6). Only adds tables. */
        private val ADD_EPHEMERALS = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `ephemerals` (`serverId` TEXT NOT NULL, `ephId` TEXT NOT NULL, " +
                        "`agentId` TEXT NOT NULL, `title` TEXT, `state` TEXT, `createdAt` INTEGER NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL, PRIMARY KEY(`serverId`, `ephId`), FOREIGN KEY(`serverId`) " +
                        "REFERENCES `servers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_ephemerals_serverId` ON `ephemerals` (`serverId`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `ephemeral_messages` (`serverId` TEXT NOT NULL, `ephId` TEXT NOT NULL, " +
                        "`position` INTEGER NOT NULL, `message` TEXT NOT NULL, PRIMARY KEY(`serverId`, `ephId`, `position`), " +
                        "FOREIGN KEY(`serverId`, `ephId`) REFERENCES `ephemerals`(`serverId`, `ephId`) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
            }
        }

        /** 2 → 3: the offline queue (T7a). Only adds a table. */
        private val ADD_OUTBOX = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `outbox` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`serverId` TEXT NOT NULL, `sessionId` TEXT NOT NULL, `text` TEXT NOT NULL, " +
                        "`createdAt` INTEGER NOT NULL, `failure` TEXT, FOREIGN KEY(`serverId`) " +
                        "REFERENCES `servers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_outbox_serverId` ON `outbox` (`serverId`)")
            }
        }

        /** 3 → 4: files of queued messages (T8e). Only adds a table. */
        private val ADD_OUTBOX_FILES = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `outbox_files` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`messageId` INTEGER NOT NULL, `position` INTEGER NOT NULL, `fileName` TEXT NOT NULL, " +
                        "`mimeType` TEXT NOT NULL, `voice` INTEGER NOT NULL, `blob` TEXT NOT NULL, `key` BLOB NOT NULL, " +
                        "`size` INTEGER NOT NULL, FOREIGN KEY(`messageId`) REFERENCES `outbox`(`id`) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_outbox_files_messageId` ON `outbox_files` (`messageId`)")
            }
        }

        /** 4 → 5: the device tools journal (S10). Only adds a table. */
        private val ADD_JOURNAL = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `journal` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`at` INTEGER NOT NULL, `server` TEXT NOT NULL, `tool` TEXT NOT NULL, " +
                        "`outcome` TEXT NOT NULL, `summary` TEXT NOT NULL, `detail` TEXT NOT NULL)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_journal_at` ON `journal` (`at`)")
            }
        }

        /** 5 → 6: the device copy of each session's newest messages (offline history). Only adds a table. */
        private val ADD_SESSION_MESSAGES = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `session_messages` (`serverId` TEXT NOT NULL, `sessionId` TEXT NOT NULL, " +
                        "`messageId` INTEGER NOT NULL, `message` TEXT NOT NULL, " +
                        "PRIMARY KEY(`serverId`, `sessionId`, `messageId`), " +
                        "FOREIGN KEY(`serverId`) REFERENCES `servers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_session_messages_serverId` ON `session_messages` (`serverId`)")
            }
        }

        /** 6 → 7: unsent composer text per chat. Only adds a table. */
        private val ADD_DRAFTS = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `drafts` (`chatKey` TEXT NOT NULL, `text` TEXT NOT NULL, PRIMARY KEY(`chatKey`))")
            }
        }

        /** 7 → 8: session titles given without network, waiting to be sent. Only adds a table. */
        private val ADD_PENDING_RENAMES = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `pending_renames` (`serverId` TEXT NOT NULL, `sessionId` TEXT NOT NULL, " +
                        "`title` TEXT NOT NULL, PRIMARY KEY(`serverId`, `sessionId`), " +
                        "FOREIGN KEY(`serverId`) REFERENCES `servers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_pending_renames_serverId` ON `pending_renames` (`serverId`)")
            }
        }

        /** 8 → 9: unread marks set without network, waiting to be sent. Only adds a table. */
        private val ADD_PENDING_UNREADS = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `pending_unreads` (`serverId` TEXT NOT NULL, `sessionId` TEXT NOT NULL, " +
                        "`unread` INTEGER NOT NULL, PRIMARY KEY(`serverId`, `sessionId`), " +
                        "FOREIGN KEY(`serverId`) REFERENCES `servers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_pending_unreads_serverId` ON `pending_unreads` (`serverId`)")
            }
        }

        /** 9 → 10: each session's instructions, sent or waiting to be sent. Only adds a table. */
        private val ADD_SESSION_INSTRUCTIONS = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `session_instructions` (`serverId` TEXT NOT NULL, `sessionId` TEXT NOT NULL, " +
                        "`text` TEXT NOT NULL, `pending` INTEGER NOT NULL, PRIMARY KEY(`serverId`, `sessionId`), " +
                        "FOREIGN KEY(`serverId`) REFERENCES `servers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_session_instructions_serverId` ON `session_instructions` (`serverId`)")
            }
        }

        /** 10 → 11: each server's avatar, only on this device. Only adds a table. */
        private val ADD_SERVER_AVATARS = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `server_avatars` (`serverId` TEXT NOT NULL, `color` INTEGER, `photo` BLOB, " +
                        "PRIMARY KEY(`serverId`), " +
                        "FOREIGN KEY(`serverId`) REFERENCES `servers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
            }
        }

        /** 11 → 12: the newest message read in each session, only on this device (first-unread S1). Only adds a table. */
        private val ADD_READ_MARKS = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `read_marks` (`serverId` TEXT NOT NULL, `sessionId` TEXT NOT NULL, `messageId` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`serverId`, `sessionId`), " +
                        "FOREIGN KEY(`serverId`) REFERENCES `servers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_read_marks_serverId` ON `read_marks` (`serverId`)")
            }
        }

        /** 12 → 13: each session's auto-play switch, only on this device (audio-autoplay S1). Only adds a table. */
        private val ADD_AUTO_PLAY = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `auto_play` (`serverId` TEXT NOT NULL, `sessionId` TEXT NOT NULL, `opened` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`serverId`, `sessionId`), " +
                        "FOREIGN KEY(`serverId`) REFERENCES `servers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_auto_play_serverId` ON `auto_play` (`serverId`)")
            }
        }

        /** 13 → 14: which agent made each journal entry (per-agent-device-tools S14). Older rows have none. */
        private val ADD_JOURNAL_AGENT = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `journal` ADD COLUMN `agentId` TEXT")
                db.execSQL("ALTER TABLE `journal` ADD COLUMN `agentName` TEXT")
            }
        }

        /**
         * 14 → 15: the avatar belongs to the agent, not the server (per-agent-device-tools S13).
         * The server avatars are dropped without migration (S12).
         */
        private val AGENT_AVATARS = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE IF EXISTS `server_avatars`")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `agent_avatars` (`serverId` TEXT NOT NULL, `agentId` TEXT NOT NULL, " +
                        "`color` INTEGER, `photo` BLOB, PRIMARY KEY(`serverId`, `agentId`), " +
                        "FOREIGN KEY(`serverId`) REFERENCES `servers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_agent_avatars_serverId` ON `agent_avatars` (`serverId`)")
            }
        }

        /**
         * 15 → 16: the avatar photo is the server's now (agent-avatar S11): `photo` is dropped, the
         * photos kept here are discarded without migration, and `color` stays. A row that only had a
         * photo ends up as the default look, so it is not copied.
         */
        private val AGENT_AVATAR_COLOR_ONLY = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `agent_avatars_new` (`serverId` TEXT NOT NULL, `agentId` TEXT NOT NULL, " +
                        "`color` INTEGER, PRIMARY KEY(`serverId`, `agentId`), " +
                        "FOREIGN KEY(`serverId`) REFERENCES `servers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL(
                    "INSERT INTO `agent_avatars_new` (`serverId`, `agentId`, `color`) " +
                        "SELECT `serverId`, `agentId`, `color` FROM `agent_avatars` WHERE `color` IS NOT NULL",
                )
                db.execSQL("DROP TABLE `agent_avatars`")
                db.execSQL("ALTER TABLE `agent_avatars_new` RENAME TO `agent_avatars`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_agent_avatars_serverId` ON `agent_avatars` (`serverId`)")
            }
        }

        /** 16 → 17: how far each session's copy got with the server (chat-sync). Only adds a table. */
        private val ADD_SESSION_SYNC = object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `session_sync` (`serverId` TEXT NOT NULL, `sessionId` TEXT NOT NULL, " +
                        "`cursor` INTEGER, `stale` INTEGER NOT NULL, `hasOlder` INTEGER NOT NULL, `drops` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`serverId`, `sessionId`), " +
                        "FOREIGN KEY(`serverId`) REFERENCES `servers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_session_sync_serverId` ON `session_sync` (`serverId`)")
            }
        }

        /**
         * 17 → 18: every message sent from here has an id of its own (chat-sync). Only adds a
         * column; the ones already waiting get a random one.
         */
        private val ADD_CLIENT_MESSAGE_ID = object : Migration(17, 18) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `outbox` ADD COLUMN `clientMessageId` TEXT")
                db.execSQL("UPDATE `outbox` SET `clientMessageId` = lower(hex(randomblob(16)))")
            }
        }

        /** 18 → 19: the folders of the sessions list and what is in them (session-folders S1). Only adds tables. */
        private val ADD_FOLDERS = object : Migration(18, 19) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `folders` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`name` TEXT NOT NULL, `position` INTEGER NOT NULL, `folded` INTEGER NOT NULL)",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `folder_items` (`serverId` TEXT NOT NULL, `sessionId` TEXT NOT NULL, " +
                        "`ephemeral` INTEGER NOT NULL, `folderId` INTEGER NOT NULL, PRIMARY KEY(`serverId`, `sessionId`, `ephemeral`), " +
                        "FOREIGN KEY(`serverId`) REFERENCES `servers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
                        "FOREIGN KEY(`folderId`) REFERENCES `folders`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_folder_items_serverId` ON `folder_items` (`serverId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_folder_items_folderId` ON `folder_items` (`folderId`)")
            }
        }

        /** 19 → 20: the SMS subscriptions, what waits for them and their latest turns (listen-sms S1, S6). Only adds tables. */
        private val ADD_SMS_SUBSCRIPTIONS = object : Migration(19, 20) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `sms_subscriptions` (`serverId` TEXT NOT NULL, `sessionId` TEXT NOT NULL, " +
                        "`agentId` TEXT NOT NULL, `agentName` TEXT NOT NULL, `number` TEXT NOT NULL, `name` TEXT, " +
                        "`purpose` TEXT NOT NULL, `hours` INTEGER NOT NULL, `until` INTEGER NOT NULL, PRIMARY KEY(`serverId`, `sessionId`), " +
                        "FOREIGN KEY(`serverId`) REFERENCES `servers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                val ofSubscription = "FOREIGN KEY(`serverId`, `sessionId`) REFERENCES `sms_subscriptions`(`serverId`, `sessionId`) " +
                    "ON UPDATE NO ACTION ON DELETE CASCADE )"
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `sms_waiting` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `serverId` TEXT NOT NULL, " +
                        "`sessionId` TEXT NOT NULL, `text` TEXT NOT NULL, `at` INTEGER NOT NULL, " + ofSubscription,
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_sms_waiting_serverId_sessionId` ON `sms_waiting` (`serverId`, `sessionId`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `sms_turns` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `serverId` TEXT NOT NULL, " +
                        "`sessionId` TEXT NOT NULL, `at` INTEGER NOT NULL, " + ofSubscription,
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_sms_turns_serverId_sessionId` ON `sms_turns` (`serverId`, `sessionId`)")
            }
        }

        /** 20 → 21: a queued message stays until the agent reads it, and may be edited (message-queue). What waits now, still waits. */
        private val ADD_OUTBOX_ON_SERVER = object : Migration(20, 21) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `outbox` ADD COLUMN `onServer` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `outbox` ADD COLUMN `replaces` TEXT")
            }
        }

        /** 21 → 22: the folders are the same on every device (folder-sync S6). Drops the ones of this phone alone. */
        private val FOLDER_SYNC = object : Migration(21, 22) {
            override fun migrate(db: SupportSQLiteDatabase) = FOLDER_SYNC_MIGRATION.forEach(db::execSQL)
        }

        /** 22 → 23: an ephemeral keeps the devices chosen in it (client-declared-tools S5). */
        private val ADD_EPHEMERAL_DEVICES = object : Migration(22, 23) {
            override fun migrate(db: SupportSQLiteDatabase) = db.execSQL(EPHEMERAL_DEVICES_MIGRATION)
        }

        /** Every schema step, oldest first: an installed database is migrated, never dropped. */
        val MIGRATIONS: Array<Migration> = arrayOf(ADD_EPHEMERALS, ADD_OUTBOX, ADD_OUTBOX_FILES, ADD_JOURNAL, ADD_SESSION_MESSAGES, ADD_DRAFTS, ADD_PENDING_RENAMES, ADD_PENDING_UNREADS, ADD_SESSION_INSTRUCTIONS, ADD_SERVER_AVATARS, ADD_READ_MARKS, ADD_AUTO_PLAY, ADD_JOURNAL_AGENT, AGENT_AVATARS, AGENT_AVATAR_COLOR_ONLY, ADD_SESSION_SYNC, ADD_CLIENT_MESSAGE_ID, ADD_FOLDERS, ADD_SMS_SUBSCRIPTIONS, ADD_OUTBOX_ON_SERVER, FOLDER_SYNC, ADD_EPHEMERAL_DEVICES)

        /** The [DatabaseKey] for this database: a new passphrase drops the old file first. */
        fun key(context: Context, keyFile: java.io.File, cipher: AesGcmCipher): DatabaseKey =
            DatabaseKey(keyFile, cipher) { context.deleteDatabase(FILE_NAME) }

        /**
         * The encrypted database (Room + SQLCipher, diseño §13.2), keyed by [key]. SQLCipher
         * clears the passphrase array it is given, so it gets a copy.
         *
         * One connection, not WAL's pool: every SQLCipher connection re-derives the key, which
         * takes seconds on a slow phone, and a cold start would pay it once per reader.
         */
        fun open(context: Context, key: DatabaseKey.Loaded): InakiDatabase {
            System.loadLibrary("sqlcipher")
            return Room.databaseBuilder(context, InakiDatabase::class.java, FILE_NAME)
                .openHelperFactory(SupportOpenHelperFactory(key.passphrase.copyOf()))
                .addMigrations(*MIGRATIONS)
                .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
                .build()
        }
    }
}
