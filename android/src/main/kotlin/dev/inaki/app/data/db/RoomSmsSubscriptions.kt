package dev.inaki.app.data.db

import androidx.room.withTransaction
import dev.inaki.core.devicetools.SmsSubscription
import dev.inaki.core.devicetools.SmsSubscriptionStore
import dev.inaki.core.devicetools.WaitingSms
import dev.inaki.core.outbox.Outbox
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.Duration
import java.time.Instant

/** [SmsSubscriptionStore] on the encrypted Room database; what is delivered goes to [outbox], which shares it. */
class RoomSmsSubscriptions(private val db: InakiDatabase, private val outbox: Outbox) : SmsSubscriptionStore {
    private val dao = db.smsSubscriptionDao()

    override fun observe(): Flow<List<SmsSubscription>> = dao.observe().map { rows -> rows.map { it.toDomain() } }

    override suspend fun all(): List<SmsSubscription> = dao.all().map { it.toDomain() }

    override suspend fun put(subscription: SmsSubscription) = with(subscription) {
        dao.put(SmsSubscriptionEntity(serverId, sessionId, agentId, agentName, number, name, purpose, hours, until.toEpochMilli()))
    }

    override suspend fun remove(serverId: String, sessionId: String) = dao.remove(serverId, sessionId)

    override suspend fun hold(subscription: SmsSubscription, text: String, at: Instant) =
        dao.hold(WaitingSmsEntity(0, subscription.serverId, subscription.sessionId, text, at.toEpochMilli()))

    override suspend fun waiting(subscription: SmsSubscription): List<WaitingSms> =
        dao.waiting(subscription.serverId, subscription.sessionId).map { WaitingSms(it.id, it.text, Instant.ofEpochMilli(it.at)) }

    override suspend fun dropWaiting(subscription: SmsSubscription) = dao.dropWaiting(subscription.serverId, subscription.sessionId)

    override suspend fun turns(subscription: SmsSubscription, since: Instant): List<Instant> =
        dao.turns(subscription.serverId, subscription.sessionId, since.toEpochMilli()).map(Instant::ofEpochMilli)

    override suspend fun deliver(subscription: SmsSubscription, ids: List<Long>, text: String, at: Instant) = db.withTransaction {
        outbox.add(subscription.serverId, subscription.sessionId, text, at.toEpochMilli())
        dao.delivered(ids)
        dao.forgetTurns(at.minus(KEEP_TURNS).toEpochMilli())
        dao.addTurn(SmsTurnEntity(0, subscription.serverId, subscription.sessionId, at.toEpochMilli()))
    }

    private fun SmsSubscriptionEntity.toDomain() =
        SmsSubscription(serverId, sessionId, agentId, agentName, number, name, purpose, hours, Instant.ofEpochMilli(until))

    private companion object {
        /** Only the last hour counts for the cap. */
        val KEEP_TURNS: Duration = Duration.ofHours(2)
    }
}
