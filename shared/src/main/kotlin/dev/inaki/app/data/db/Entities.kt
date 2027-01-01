package dev.inaki.app.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import dev.inaki.core.servers.PendingFolder

@Entity(tableName = "servers")
data class ServerEntity(
    @PrimaryKey val id: String,
    val alias: String,
    val url: String,
    val port: Int?,
    val deviceId: String?,
    val userId: String?,
    val userName: String?,
    val userRole: String?,
    /** Key pin of a self-signed server (S15); null for a CA-valid one or when unpaired. */
    val certPin: String?,
    /** `Last-Event-ID` of this server's `/v1/events` stream. */
    val lastEventId: Long?,
)

@Entity(
    tableName = "agents",
    primaryKeys = ["serverId", "agentId"],
    foreignKeys = [
        ForeignKey(ServerEntity::class, ["id"], ["serverId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("serverId")],
)
data class AgentEntity(
    val serverId: String,
    val agentId: String,
    val name: String,
    val description: String?,
    /** Order as `GET /v1/me` returned them. */
    val position: Int,
)

/** Cached persistent sessions and Bandejas. Identified by (server, session) (diseño §13.1). */
@Entity(
    tableName = "sessions",
    primaryKeys = ["serverId", "sessionId"],
    foreignKeys = [
        ForeignKey(ServerEntity::class, ["id"], ["serverId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("serverId")],
)
data class SessionEntity(
    val serverId: String,
    val sessionId: String,
    val agentId: String,
    val kind: String,
    val title: String?,
    val createdAt: String,
    val updatedAt: String,
    val unread: Int,
    val working: Boolean,
)

/** Ephemeral sessions (S9): they live only here; the server keeps nothing of them. */
@Entity(
    tableName = "ephemerals",
    primaryKeys = ["serverId", "ephId"],
    foreignKeys = [
        ForeignKey(ServerEntity::class, ["id"], ["serverId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("serverId")],
)
data class EphemeralEntity(
    val serverId: String,
    val ephId: String,
    val agentId: String,
    val title: String?,
    /** The `estado` of the last `final`, as JSON; null before the first turn. */
    val state: String?,
    val createdAt: Long,
    val updatedAt: Long,
    /** The ids of the devices chosen in it, as a JSON list; null for none. */
    val devices: String? = null,
)

/** One message of an ephemeral's history, as JSON in the `final` shape, at its [position]. */
@Entity(
    tableName = "ephemeral_messages",
    primaryKeys = ["serverId", "ephId", "position"],
    foreignKeys = [
        ForeignKey(
            EphemeralEntity::class,
            ["serverId", "ephId"],
            ["serverId", "ephId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class EphemeralMessageEntity(
    val serverId: String,
    val ephId: String,
    val position: Int,
    val message: String,
)

/**
 * The device copy of a persistent session's newest messages (offline history), as JSON in the
 * `GET .../messages` shape. It references the server, not the session: a refreshed session list
 * rewrites every session row, and the copy must outlive that.
 */
@Entity(
    tableName = "session_messages",
    primaryKeys = ["serverId", "sessionId", "messageId"],
    foreignKeys = [
        ForeignKey(ServerEntity::class, ["id"], ["serverId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("serverId")],
)
data class SessionMessageEntity(
    val serverId: String,
    val sessionId: String,
    /** The server's message id (history.db rowid): newer messages have higher ids. */
    val messageId: Long,
    val message: String,
)

/**
 * How far the copy of a session ([SessionMessageEntity]) got with the server. Kept apart from the
 * messages: ones that arrive live are stored ahead of rows still to be asked for.
 */
@Entity(
    tableName = "session_sync",
    primaryKeys = ["serverId", "sessionId"],
    foreignKeys = [
        ForeignKey(ServerEntity::class, ["id"], ["serverId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("serverId")],
)
data class SessionSyncEntity(
    val serverId: String,
    val sessionId: String,
    /** Everything up to this id is here and will not change; null when never caught up. */
    val cursor: Long? = null,
    /** Events were lost: the next catch-up starts from the newest page. */
    val stale: Boolean = false,
    /** The server has messages older than the ones kept. */
    val hasOlder: Boolean = false,
    /** Rewinds applied to the copy. */
    val drops: Long = 0,
)

/** Messages on their way (S10): every one is kept here, encrypted, until the server has it. */
@Entity(
    tableName = "outbox",
    foreignKeys = [
        ForeignKey(ServerEntity::class, ["id"], ["serverId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("serverId")],
)
data class OutboxEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val serverId: String,
    val sessionId: String,
    val text: String,
    val createdAt: Long,
    val failure: String? = null,
    /** Sent with it, so the server recognises the message if it is sent again. */
    val clientMessageId: String? = null,
    /** The server has it and the agent has not read it yet (message-queue). */
    @ColumnInfo(defaultValue = "0") val onServer: Boolean = false,
    /** It was edited: the client id of the original, to take back before this is sent (message-queue). */
    val replaces: String? = null,
)

/**
 * A file of a queued message (S16). The file itself is sealed in the app's private storage;
 * its [key] lives only here, in the encrypted database.
 */
@Entity(
    tableName = "outbox_files",
    foreignKeys = [
        ForeignKey(OutboxEntity::class, ["id"], ["messageId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("messageId")],
)
data class OutboxFileEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val messageId: Long,
    val position: Int,
    val fileName: String,
    val mimeType: String,
    val voice: Boolean,
    val blob: String,
    val key: ByteArray,
    val size: Long,
)

/** One entry of the device tools journal (S10); [at] is epoch millis, [outcome] the enum name. */
@Entity(tableName = "journal", indices = [Index("at")])
data class JournalEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val at: Long,
    val server: String,
    val tool: String,
    val outcome: String,
    val summary: String,
    val detail: String,
    val agentId: String? = null,
    val agentName: String? = null,
)

/** What the person started writing in a chat and has not sent: only on this device, encrypted. */
@Entity(tableName = "drafts")
data class DraftEntity(
    @PrimaryKey val chatKey: String,
    val text: String,
)

/**
 * The newest message the person had on screen in one session (first-unread S1): opening it again with
 * unread messages starts right after this one. Only on this device. It references the server, not the
 * session, like [PendingRenameEntity]: a refreshed session list rewrites every session row.
 */
@Entity(
    tableName = "read_marks",
    primaryKeys = ["serverId", "sessionId"],
    foreignKeys = [
        ForeignKey(ServerEntity::class, ["id"], ["serverId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("serverId")],
)
data class ReadMarkEntity(
    val serverId: String,
    val sessionId: String,
    val messageId: Long,
)

/**
 * A session title given without network, waiting to reach the server: one per session, the
 * last one given. It references the server, not the session, like [SessionMessageEntity]: a
 * refreshed session list rewrites every session row.
 */
@Entity(
    tableName = "pending_renames",
    primaryKeys = ["serverId", "sessionId"],
    foreignKeys = [
        ForeignKey(ServerEntity::class, ["id"], ["serverId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("serverId")],
)
data class PendingRenameEntity(
    val serverId: String,
    val sessionId: String,
    val title: String,
)

/** An unread mark set without network, waiting to reach the server: one per session, the last state given. */
@Entity(
    tableName = "pending_unreads",
    primaryKeys = ["serverId", "sessionId"],
    foreignKeys = [
        ForeignKey(ServerEntity::class, ["id"], ["serverId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("serverId")],
)
data class PendingUnreadEntity(
    val serverId: String,
    val sessionId: String,
    val unread: Boolean,
)

/**
 * A session's own instructions for the agent, as kept on this device: what the server last
 * gave, or ([pending]) what was given without network and waits to be sent. One per session;
 * it references the server, not the session, like [PendingRenameEntity].
 */
@Entity(
    tableName = "session_instructions",
    primaryKeys = ["serverId", "sessionId"],
    foreignKeys = [
        ForeignKey(ServerEntity::class, ["id"], ["serverId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("serverId")],
)
data class SessionInstructionsEntity(
    val serverId: String,
    val sessionId: String,
    val text: String,
    val pending: Boolean,
)

/**
 * The color of an agent's initial on this device only (per-agent-device-tools S13; null = the one
 * derived from its key). The server never sees it. The photo is not here: it is the server's, kept
 * as a file (agent-avatar S9, S11).
 */
@Entity(
    tableName = "agent_avatars",
    primaryKeys = ["serverId", "agentId"],
    foreignKeys = [
        ForeignKey(ServerEntity::class, ["id"], ["serverId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("serverId")],
)
data class AgentAvatarEntity(
    val serverId: String,
    val agentId: String,
    val color: Int?,
)

/**
 * A session whose agent's audio replies play by themselves (audio-autoplay S1): a row while the
 * switch is on, none while it is off. [opened] is when its listening window last opened (S3).
 * It references the server, not the session, like [ReadMarkEntity].
 */
@Entity(
    tableName = "auto_play",
    primaryKeys = ["serverId", "sessionId"],
    foreignKeys = [
        ForeignKey(ServerEntity::class, ["id"], ["serverId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("serverId")],
)
data class AutoPlayEntity(
    val serverId: String,
    val sessionId: String,
    val opened: Long,
)

/** A folder of the sessions list as this device shows it; the fold is only its own (folder-sync S1). */
@Entity(tableName = "folders")
data class FolderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** Lower goes first; a new folder goes above the rest. */
    val position: Int,
    val folded: Boolean,
)

/** The folder a session or an ephemeral is filed in: one at most (session-folders S1). */
@Entity(
    tableName = "folder_items",
    primaryKeys = ["serverId", "sessionId", "ephemeral"],
    foreignKeys = [
        ForeignKey(entity = ServerEntity::class, parentColumns = ["id"], childColumns = ["serverId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = FolderEntity::class, parentColumns = ["id"], childColumns = ["folderId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("serverId"), Index("folderId")],
)
data class FolderItemEntity(
    val serverId: String,
    val sessionId: String,
    val ephemeral: Boolean,
    val folderId: Long,
)

/**
 * A folder on a server (folder-sync S2): a folder with sessions of several servers has one copy on
 * each. Its name and position are the ones it will have once what waits is sent.
 */
@Entity(
    tableName = "folder_copies",
    primaryKeys = ["serverId", "remoteId"],
    foreignKeys = [
        ForeignKey(entity = ServerEntity::class, parentColumns = ["id"], childColumns = ["serverId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = FolderEntity::class, parentColumns = ["id"], childColumns = ["folderId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("serverId"), Index("folderId")],
)
data class FolderCopyEntity(
    val serverId: String,
    val remoteId: String,
    val folderId: Long,
    val name: String,
    val position: Int,
)

/** What a server has still to hear about one of its folders (folder-sync S4), also after the folder is gone from here. */
@Entity(
    tableName = "pending_folders",
    primaryKeys = ["serverId", "remoteId"],
    foreignKeys = [
        ForeignKey(entity = ServerEntity::class, parentColumns = ["id"], childColumns = ["serverId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("serverId")],
)
data class PendingFolderEntity(
    val serverId: String,
    val remoteId: String,
    val action: PendingFolder.Action,
    val name: String?,
    val position: Int?,
    val edited: Boolean,
)

/** The folder a session was put in, still to be sent; null takes it out (folder-sync S4). */
@Entity(
    tableName = "pending_filings",
    primaryKeys = ["serverId", "sessionId"],
    foreignKeys = [
        ForeignKey(entity = ServerEntity::class, parentColumns = ["id"], childColumns = ["serverId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = FolderEntity::class, parentColumns = ["id"], childColumns = ["folderId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("serverId"), Index("folderId")],
)
data class PendingFilingEntity(
    val serverId: String,
    val sessionId: String,
    val folderId: Long?,
)

/** An agent listening to the SMS of a number, in that session (listen-sms S1). Only on this device. */
@Entity(
    tableName = "sms_subscriptions",
    primaryKeys = ["serverId", "sessionId"],
    foreignKeys = [
        ForeignKey(entity = ServerEntity::class, parentColumns = ["id"], childColumns = ["serverId"], onDelete = ForeignKey.CASCADE),
    ],
)
data class SmsSubscriptionEntity(
    val serverId: String,
    val sessionId: String,
    val agentId: String,
    val agentName: String,
    val number: String,
    val name: String?,
    val purpose: String,
    val hours: Int,
    val until: Long,
)

/** An SMS received and not yet in its session (listen-sms S6). */
@Entity(
    tableName = "sms_waiting",
    foreignKeys = [
        ForeignKey(
            entity = SmsSubscriptionEntity::class,
            parentColumns = ["serverId", "sessionId"],
            childColumns = ["serverId", "sessionId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("serverId", "sessionId")],
)
data class WaitingSmsEntity(
    @PrimaryKey(autoGenerate = true) val id: Long,
    val serverId: String,
    val sessionId: String,
    val text: String,
    val at: Long,
)

/** A turn that SMS started, for the cap per hour (listen-sms S6). */
@Entity(
    tableName = "sms_turns",
    foreignKeys = [
        ForeignKey(
            entity = SmsSubscriptionEntity::class,
            parentColumns = ["serverId", "sessionId"],
            childColumns = ["serverId", "sessionId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("serverId", "sessionId")],
)
data class SmsTurnEntity(
    @PrimaryKey(autoGenerate = true) val id: Long,
    val serverId: String,
    val sessionId: String,
    val at: Long,
)
