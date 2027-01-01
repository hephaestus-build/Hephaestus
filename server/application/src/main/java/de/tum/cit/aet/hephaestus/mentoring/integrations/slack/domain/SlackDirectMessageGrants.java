package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
@Transactional
public class SlackDirectMessageGrants {
    private final JdbcClient jdbc;
    private final OwnerScope owners;

    /** A backup cannot prove that the owner still wants direct messages. */
    public void clearRestoredGrants() {
        var workspaces = jdbc.sql(
                        "SELECT id FROM public.workspace WHERE organization_id = public.current_organization() ORDER BY id")
                .query((row, index) -> row.getLong(1))
                .list();
        for (long workspace : workspaces) owners.inWorkspaceJob(workspace, () -> deleteByWorkspaceId(workspace));
    }

    public void grant(long workspace, long account, long connection, String user) {
        owners.keepWorkspaceJob(workspace);
        jdbc.sql("""
                INSERT INTO slack.direct_message_grant(workspace_id, account_id, connection_id, slack_user_id)
                VALUES (?,?,?,?) ON CONFLICT (account_id,workspace_id) DO NOTHING
                """)
                .param(workspace)
                .param(account)
                .param(connection)
                .param(user)
                .update();
        if (!allows(workspace, account, connection, user)) throw new IllegalStateException("Slack identity changed");
    }

    public boolean allows(long workspace, long account, long connection, String user) {
        owners.ofJob(account);
        return jdbc.sql("""
                SELECT 1 FROM slack.direct_message_grant
                WHERE workspace_id=? AND account_id=? AND connection_id=? AND slack_user_id=?
                """)
                .param(workspace)
                .param(account)
                .param(connection)
                .param(user)
                .query(Integer.class)
                .optional()
                .isPresent();
    }

    /** Refuse while a withdrawal holds the row, including when it has not committed yet. */
    public boolean hold(long workspace, long account, long connection, String user) {
        owners.keepWorkspaceJob(workspace);
        return jdbc.sql("""
                SELECT 1 FROM slack.direct_message_grant
                WHERE workspace_id=? AND account_id=? AND connection_id=? AND slack_user_id=?
                FOR KEY SHARE SKIP LOCKED
                """)
                .param(workspace)
                .param(account)
                .param(connection)
                .param(user)
                .query(Integer.class)
                .optional()
                .isPresent();
    }

    public void revokeMember(long workspace, long account) {
        owners.inWorkspaceJob(
                workspace,
                () -> jdbc.sql("DELETE FROM slack.direct_message_grant WHERE workspace_id=? AND account_id=?")
                        .param(workspace)
                        .param(account)
                        .update());
    }

    /** Unlink runs as the account that owns the grant, including when its memberships span workspaces. */
    public void revokeUnlinked(long account, Grant grant) {
        owners.ofJob(account);
        jdbc.sql("""
                DELETE FROM slack.direct_message_grant
                WHERE workspace_id=? AND account_id=? AND connection_id=? AND slack_user_id=? AND granted_at=?
                """)
                .param(grant.workspaceId())
                .param(account)
                .param(grant.connectionId())
                .param(grant.slackUserId())
                .param(Timestamp.from(grant.grantedAt()))
                .update();
    }

    public void disconnect(long workspace, long connection) {
        owners.inWorkspaceJob(
                workspace,
                () -> jdbc.sql("DELETE FROM slack.direct_message_grant WHERE workspace_id=? AND connection_id=?")
                        .param(workspace)
                        .param(connection)
                        .update());
    }

    public int deleteByWorkspaceId(long workspace) {
        owners.keepWorkspaceJob(workspace);
        return jdbc.sql("DELETE FROM slack.direct_message_grant WHERE workspace_id=?")
                .param(workspace)
                .update();
    }

    public int deleteByAccountId(long account) {
        owners.ofJob(account);
        return jdbc.sql("DELETE FROM slack.direct_message_grant WHERE account_id=?")
                .param(account)
                .update();
    }

    public record Grant(long workspaceId, long connectionId, String slackUserId, Instant grantedAt) {}

    public Optional<Grant> find(long workspace, long account) {
        owners.keepWorkspaceJob(workspace);
        return jdbc.sql("""
                SELECT workspace_id,connection_id,slack_user_id,granted_at FROM slack.direct_message_grant
                WHERE workspace_id=? AND account_id=?
                """).param(workspace).param(account).query(Grant.class).optional();
    }

    public List<Grant> findByAccountId(long account) {
        owners.ofJob(account);
        return jdbc.sql("""
                SELECT workspace_id,connection_id,slack_user_id,granted_at FROM slack.direct_message_grant
                WHERE account_id=? ORDER BY workspace_id
                """).param(account).query(Grant.class).list().stream()
                .map(Objects::requireNonNull)
                .toList();
    }
}
