package dev.inaki.app.data.db

/**
 * What the stores need of the local database. Each app declares its own Room database with these
 * entities and implements this: how the file is opened, encrypted and migrated is its business.
 */
interface InakiDaos {
    fun serverDao(): ServerDao
    fun agentDao(): AgentDao
    fun sessionDao(): SessionDao
    fun ephemeralDao(): EphemeralDao
    fun outboxDao(): OutboxDao
    fun journalDao(): JournalDao
    fun sessionMessageDao(): SessionMessageDao
    fun draftDao(): DraftDao
    fun pendingRenameDao(): PendingRenameDao
    fun pendingUnreadDao(): PendingUnreadDao
    fun sessionInstructionsDao(): SessionInstructionsDao
    fun agentAvatarDao(): AgentAvatarDao
    fun readMarkDao(): ReadMarkDao
    fun autoPlayDao(): AutoPlayDao
    fun folderDao(): FolderDao
    fun smsSubscriptionDao(): SmsSubscriptionDao
}
