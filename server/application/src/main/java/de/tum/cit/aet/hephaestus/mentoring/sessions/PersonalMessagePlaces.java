package de.tum.cit.aet.hephaestus.mentoring.sessions;

import de.tum.cit.aet.hephaestus.context.connections.integrations.DirectReplies.Place;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.MessageId;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation.DirectMessage;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
@Transactional
public class PersonalMessagePlaces {
    private final JdbcClient jdbc;
    private final OwnerScope owners;

    /** A restore can replay a deletion after the address row itself has gone. */
    static UUID conversation(long workspace, String team) {
        return UUID.nameUUIDFromBytes((workspace + "/" + team).getBytes(StandardCharsets.UTF_8));
    }

    static UUID address(long workspace, String team, String channel, String stamp) {
        return UUID.nameUUIDFromBytes(
                (conversation(workspace, team) + "/" + channel + "/" + stamp).getBytes(StandardCharsets.UTF_8));
    }

    /** Deleting a place also deletes its delivery receipts. */
    public void erase(Receiver receiver) {
        owners.keepWorkspaceJob(receiver.workspaceId());
        jdbc.sql("""
                DELETE FROM personal_message_place
                WHERE organization_id=current_organization() AND workspace_id=? AND connection_id=?
                """)
                .param(receiver.workspaceId())
                .param(receiver.connectionId())
                .update();
    }

    /** A deletion without a sender still closes the address before a delayed answer can leave. */
    public void withdraw(long workspace, String team, String channel, String stamp) {
        owners.keepWorkspaceJob(workspace);
        jdbc.sql("""
                UPDATE personal_message_place SET removed=true
                WHERE organization_id=current_organization() AND workspace_id=? AND id=?
                """)
                .param(workspace)
                .param(address(workspace, team, channel, stamp))
                .update();
    }

    /** Only the verified inbox can allocate a place. A later delivery cannot change its recipient. */
    public Optional<Place> remember(DirectMessage input) {
        var source = input.source();
        var receiver = source.cause().receiver();
        var fact = source.event();
        owners.keepWorkspaceJob(receiver.workspaceId());
        if (fact.type().equals(EventType.COMMENT_EDITED)) {
            var revision = fact.version().orElseThrow().value();
            return jdbc.sql("""
                    UPDATE personal_message_place SET revision=?
                    WHERE organization_id=current_organization() AND workspace_id=? AND connection_id=?
                      AND account_id=? AND channel=? AND sender=? AND native_id=?
                      AND thread IS NOT DISTINCT FROM ? AND NOT removed AND revision<=?
                    RETURNING *
                    """)
                    .param(revision)
                    .param(receiver.workspaceId())
                    .param(receiver.connectionId())
                    .param(input.accountId())
                    .param(fact.thread().orElseThrow())
                    .param(fact.subject().orElseThrow())
                    .param(fact.message().orElseThrow().value())
                    .param(fact.parent().map(MessageId::value).orElse(null))
                    .param(revision)
                    .query(StoredPlace.class)
                    .optional()
                    .map(StoredPlace::place);
        }
        return jdbc.sql("""
                INSERT INTO personal_message_place AS stored
                  (id,workspace_id,account_id,connection_id,channel,sender,native_id,thread,revision,removed)
                VALUES (?,?,?,?,?,?,?,?,?,?)
                ON CONFLICT (organization_id,workspace_id,connection_id,channel,native_id)
                DO UPDATE SET revision=excluded.revision,removed=excluded.removed
                WHERE stored.account_id=excluded.account_id AND stored.sender=excluded.sender
                  AND (stored.thread IS NOT DISTINCT FROM excluded.thread OR excluded.removed)
                  AND (excluded.removed OR (NOT stored.removed AND stored.revision<=excluded.revision))
                RETURNING *
                """)
                .param(address(
                        receiver.workspaceId(),
                        input.team(),
                        fact.thread().orElseThrow(),
                        fact.message().orElseThrow().value()))
                .param(receiver.workspaceId())
                .param(input.accountId())
                .param(receiver.connectionId())
                .param(fact.thread().orElseThrow())
                .param(fact.subject().orElseThrow())
                .param(fact.message().orElseThrow().value())
                .param(fact.parent().map(MessageId::value).orElse(null))
                .param(fact.version().orElseThrow().value())
                .param(fact.type().equals(EventType.COMMENT_REMOVED))
                .query(StoredPlace.class)
                .optional()
                .map(StoredPlace::place);
    }

    public Optional<Place> find(long workspace, long account, UUID id) {
        owners.keepWorkspaceJob(workspace);
        return jdbc.sql("""
                SELECT * FROM personal_message_place
                WHERE workspace_id=? AND account_id=? AND id=? AND organization_id=current_organization()
                """)
                .param(workspace)
                .param(account)
                .param(id)
                .query(StoredPlace.class)
                .optional()
                .map(StoredPlace::place);
    }

    public record Attempt(
            boolean send, String state, @Nullable String nativeId) {}

    private record Receipt(
            UUID place, String key, String state, @Nullable String nativeId) {}

    /** Commit the claim before the network call. An unknown outcome cannot safely be retried as a new post. */
    public Attempt claim(Place place, UUID message, String key, boolean removing) {
        long workspace = place.receiver().workspaceId();
        owners.keepWorkspaceJob(workspace);
        var refused = new Attempt(false, "refused", null);
        if ((place.removed() && !removing)
                || jdbc.sql("""
                SELECT * FROM personal_message_place
                WHERE workspace_id=? AND account_id=? AND id=? AND organization_id=current_organization()
                FOR UPDATE
                """)
                        .param(workspace)
                        .param(place.account())
                        .param(place.id())
                        .query(StoredPlace.class)
                        .optional()
                        .map(StoredPlace::place)
                        .filter(place::equals)
                        .isEmpty()) return refused;
        String state = removing ? "removed" : "sending";
        int inserted = jdbc.sql("""
                INSERT INTO personal_message_delivery
                    (workspace_id,account_id,message_id,place_id,connection_id,channel,delivery_key,state,updated_at)
                VALUES (?,?,?,?,?,?,?,?,now()) ON CONFLICT DO NOTHING
                """)
                .param(workspace)
                .param(place.account())
                .param(message)
                .param(place.id())
                .param(place.receiver().connectionId())
                .param(place.channel())
                .param(key)
                .param(state)
                .update();
        if (inserted == 1) return new Attempt(!removing, state, null);
        var previous = jdbc.sql("""
                SELECT place_id AS place,delivery_key AS key,state,native_id FROM personal_message_delivery
                WHERE organization_id=current_organization() AND workspace_id=? AND account_id=? AND message_id=?
                FOR UPDATE
                """)
                .param(workspace)
                .param(place.account())
                .param(message)
                .query(Receipt.class)
                .single();
        if (!previous.place().equals(place.id())) return refused;
        if (previous.key().equals(key)
                || previous.state().equals("sending")
                || previous.state().equals("removed")) return new Attempt(false, previous.state(), previous.nativeId());
        if (previous.nativeId() == null) return refused;
        jdbc.sql("""
                UPDATE personal_message_delivery SET state='sending',delivery_key=?,updated_at=now()
                WHERE organization_id=current_organization() AND workspace_id=? AND account_id=? AND message_id=? AND place_id=?
                """)
                .param(key)
                .param(workspace)
                .param(place.account())
                .param(message)
                .param(place.id())
                .update();
        return new Attempt(true, "sending", previous.nativeId());
    }

    public void complete(Place place, UUID message, String key, @Nullable String sent, boolean removing) {
        long workspace = place.receiver().workspaceId();
        owners.keepWorkspaceJob(workspace);
        jdbc.sql("""
                UPDATE personal_message_delivery SET state=?,native_id=coalesce(?,native_id),updated_at=now()
                WHERE organization_id=current_organization() AND workspace_id=? AND account_id=? AND message_id=?
                  AND place_id=? AND delivery_key=? AND state='sending'
                """)
                .param(sent == null ? "refused" : removing ? "removed" : "confirmed")
                .param(sent)
                .param(workspace)
                .param(place.account())
                .param(message)
                .param(place.id())
                .param(key)
                .update();
    }

    private record StoredPlace(
            UUID id,
            long workspaceId,
            long connectionId,
            long accountId,
            String sender,
            String channel,
            String nativeId,
            @Nullable String thread,
            String revision,
            boolean removed) {
        Place place() {
            return new Place(
                    id,
                    new Receiver(workspaceId, connectionId),
                    accountId,
                    sender,
                    channel,
                    nativeId,
                    Optional.ofNullable(thread),
                    revision,
                    removed);
        }
    }
}
