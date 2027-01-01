package de.tum.cit.aet.hephaestus.mentoring.runtime;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.connections.integrations.DirectReplies.Place;
import de.tum.cit.aet.hephaestus.connections.integrations.Observation.DirectMessage;
import de.tum.cit.aet.hephaestus.connections.integrations.Observation.Kind;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
@Transactional
class PersonalMessagePlaces {
    private final JdbcClient jdbc;
    private final OwnerScope owners;

    /** Only the verified inbox can allocate a place. A later delivery cannot change its recipient. */
    Optional<Place> remember(DirectMessage input) {
        var source = input.source();
        var receiver = source.cause().receiver();
        var fact = source.event();
        owners.keepWorkspaceJob(receiver.workspaceId());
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
                .param(UUID.randomUUID())
                .param(receiver.workspaceId())
                .param(input.accountId())
                .param(receiver.connectionId())
                .param(fact.thread().orElseThrow())
                .param(fact.subject().orElseThrow())
                .param(fact.message().orElseThrow())
                .param(fact.parent().orElse(null))
                .param(fact.version().orElseThrow())
                .param(fact.kind() == Kind.MESSAGE_REMOVED)
                .query(PersonalMessagePlaces::place)
                .optional();
    }

    Optional<Place> find(long workspace, long account, UUID id) {
        owners.keepWorkspaceJob(workspace);
        return jdbc.sql("""
                SELECT * FROM personal_message_place
                WHERE workspace_id=? AND account_id=? AND id=? AND organization_id=current_organization()
                """)
                .param(workspace)
                .param(account)
                .param(id)
                .query(PersonalMessagePlaces::place)
                .optional();
    }

    private static Place place(ResultSet row, int index) throws SQLException {
        return new Place(
                Objects.requireNonNull(row.getObject("id", UUID.class)),
                new Receiver(row.getLong("workspace_id"), row.getLong("connection_id")),
                row.getLong("account_id"),
                Objects.requireNonNull(row.getString("sender")),
                Objects.requireNonNull(row.getString("channel")),
                Objects.requireNonNull(row.getString("native_id")),
                Optional.ofNullable(row.getString("thread")),
                Objects.requireNonNull(row.getString("revision")),
                row.getBoolean("removed"));
    }
}
