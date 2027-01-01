package dev.inaki.app.data.db

/**
 * Brings an installed database to the folders that are the same on every device (folder-sync S6).
 * The ones of this device alone go: they start from scratch. Nothing else is touched.
 */
val FOLDER_SYNC_MIGRATION: List<String> = listOf(
    "DELETE FROM `folder_items`",
    "DELETE FROM `folders`",
    "CREATE TABLE IF NOT EXISTS `folder_copies` (`serverId` TEXT NOT NULL, `remoteId` TEXT NOT NULL, " +
        "`folderId` INTEGER NOT NULL, `name` TEXT NOT NULL, `position` INTEGER NOT NULL, PRIMARY KEY(`serverId`, " +
        "`remoteId`), FOREIGN KEY(`serverId`) REFERENCES `servers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
        "FOREIGN KEY(`folderId`) REFERENCES `folders`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    "CREATE INDEX IF NOT EXISTS `index_folder_copies_serverId` ON `folder_copies` (`serverId`)",
    "CREATE INDEX IF NOT EXISTS `index_folder_copies_folderId` ON `folder_copies` (`folderId`)",
    "CREATE TABLE IF NOT EXISTS `pending_folders` (`serverId` TEXT NOT NULL, `remoteId` TEXT NOT NULL, " +
        "`action` TEXT NOT NULL, `name` TEXT, `position` INTEGER, `edited` INTEGER NOT NULL, PRIMARY " +
        "KEY(`serverId`, `remoteId`), FOREIGN KEY(`serverId`) REFERENCES `servers`(`id`) ON UPDATE NO ACTION ON " +
        "DELETE CASCADE )",
    "CREATE INDEX IF NOT EXISTS `index_pending_folders_serverId` ON `pending_folders` (`serverId`)",
    "CREATE TABLE IF NOT EXISTS `pending_filings` (`serverId` TEXT NOT NULL, `sessionId` TEXT NOT NULL, " +
        "`folderId` INTEGER, PRIMARY KEY(`serverId`, `sessionId`), FOREIGN KEY(`serverId`) REFERENCES " +
        "`servers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`folderId`) REFERENCES " +
        "`folders`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    "CREATE INDEX IF NOT EXISTS `index_pending_filings_serverId` ON `pending_filings` (`serverId`)",
    "CREATE INDEX IF NOT EXISTS `index_pending_filings_folderId` ON `pending_filings` (`folderId`)",
)
