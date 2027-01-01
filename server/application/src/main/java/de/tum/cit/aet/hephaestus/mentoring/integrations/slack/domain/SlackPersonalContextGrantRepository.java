package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
public interface SlackPersonalContextGrantRepository extends Repository<SlackPersonalContextGrant, Long> {

    /** The active grant's generation, share-locked; a row that a writer holds is skipped, not waited for. */
    @Query(value = """
            SELECT generation FROM slack.personal_context_grant
            WHERE workspace_id = :workspaceId AND account_id = :accountId AND connection_id = :connectionId
                AND team_id = :teamId AND slack_user_id = :slackUserId AND terms_version = :terms
                AND revoked_at IS NULL
            FOR SHARE SKIP LOCKED
            """, nativeQuery = true)
    Optional<Long> lockActive(
            @Param("workspaceId") long workspaceId,
            @Param("accountId") long accountId,
            @Param("connectionId") long connectionId,
            @Param("teamId") String teamId,
            @Param("slackUserId") String slackUserId,
            @Param("terms") int terms);

    /** Whether an active grant is there, by a plain read, which a held row does not stop. */
    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM slack.personal_context_grant
            WHERE workspace_id = :workspaceId AND account_id = :accountId AND connection_id = :connectionId
                AND team_id = :teamId AND slack_user_id = :slackUserId AND terms_version = :terms
                AND revoked_at IS NULL)
            """, nativeQuery = true)
    boolean isActive(
            @Param("workspaceId") long workspaceId,
            @Param("accountId") long accountId,
            @Param("connectionId") long connectionId,
            @Param("teamId") String teamId,
            @Param("slackUserId") String slackUserId,
            @Param("terms") int terms);

    List<SlackPersonalContextGrant> findByWorkspaceIdAndAccountId(long workspaceId, long accountId);

    /** One binding as the owner grants it. */
    record NewGrant(long workspaceId, long accountId, long connectionId, String teamId, String slackUserId) {}

    /**
     * Grants again, with a new generation; a grant that is already active under these terms stays as it is. The update
     * takes its generation after it holds the row, so it is above every revocation that committed before it.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
            INSERT INTO slack.personal_context_grant
                (workspace_id, account_id, connection_id, team_id, slack_user_id, generation, terms_version,
                    granted_at, revoked_at)
            VALUES (:#{#g.workspaceId()}, :#{#g.accountId()}, :#{#g.connectionId()}, :#{#g.teamId()},
                :#{#g.slackUserId()},
                nextval(pg_get_serial_sequence('slack.personal_context_grant', 'id')), :terms, :now, NULL)
            ON CONFLICT (account_id, connection_id) DO UPDATE SET team_id = excluded.team_id,
                slack_user_id = excluded.slack_user_id,
                generation = nextval(pg_get_serial_sequence('slack.personal_context_grant', 'id')),
                terms_version = excluded.terms_version, granted_at = excluded.granted_at, revoked_at = NULL
            WHERE personal_context_grant.workspace_id = excluded.workspace_id
                AND (personal_context_grant.revoked_at IS NOT NULL
                    OR personal_context_grant.team_id <> excluded.team_id
                    OR personal_context_grant.slack_user_id <> excluded.slack_user_id
                    OR personal_context_grant.terms_version <> excluded.terms_version)
            """, nativeQuery = true)
    int grant(@Param("g") NewGrant g, @Param("terms") int terms, @Param("now") Instant now);

    /** Revokes one binding's grant and advances its generation in the same statement. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
            UPDATE slack.personal_context_grant
            SET revoked_at = :now, generation = nextval(pg_get_serial_sequence('slack.personal_context_grant', 'id'))
            WHERE workspace_id = :workspaceId AND account_id = :accountId AND connection_id = :connectionId
                AND revoked_at IS NULL
            """, nativeQuery = true)
    int revoke(
            @Param("workspaceId") long workspaceId,
            @Param("accountId") long accountId,
            @Param("connectionId") long connectionId,
            @Param("now") Instant now);

    /** Revokes every grant that a member holds in the workspace they leave. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
            UPDATE slack.personal_context_grant
            SET revoked_at = :now, generation = nextval(pg_get_serial_sequence('slack.personal_context_grant', 'id'))
            WHERE workspace_id = :workspaceId AND account_id = :accountId AND revoked_at IS NULL
            """, nativeQuery = true)
    int revokeMember(
            @Param("workspaceId") long workspaceId, @Param("accountId") long accountId, @Param("now") Instant now);

    @WorkspaceAgnostic("A person's Slack link spans the workspaces of its team; unlinking ends each grant")
    List<SlackPersonalContextGrant> findByAccountIdAndRevokedAtIsNull(long accountId);

    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("A database restore can bring back a revoked grant in any workspace")
    @Modifying
    @Query(value = """
            UPDATE slack.personal_context_grant
            SET revoked_at = :now, generation = nextval(pg_get_serial_sequence('slack.personal_context_grant', 'id'))
            WHERE revoked_at IS NULL
            """, nativeQuery = true)
    int revokeAll(@Param("now") Instant now);

    @WorkspaceAgnostic("A person's own export holds their grants in every workspace")
    List<SlackPersonalContextGrant> findByAccountId(long accountId);

    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Account erasure and absorption remove one account's records in every workspace")
    @Modifying
    @Query("DELETE FROM SlackPersonalContextGrant g WHERE g.accountId = :accountId")
    int deleteByAccountId(@Param("accountId") long accountId);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("DELETE FROM SlackPersonalContextGrant g WHERE g.workspaceId = :workspaceId")
    int deleteByWorkspaceId(@Param("workspaceId") long workspaceId);
}
