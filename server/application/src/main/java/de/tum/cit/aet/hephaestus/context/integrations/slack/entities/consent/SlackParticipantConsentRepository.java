package de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent;

import java.time.Instant;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Scoped access to per-person Slack consent rows. Every read carries the {@code workspace_id} predicate the tenancy
 * {@code StatementInspector} requires; the upsert is an {@code INSERT … ON CONFLICT} (INSERTs are exempt — creating a
 * row that already names its workspace cannot leak across tenants).
 */
@Transactional(readOnly = true)
public interface SlackParticipantConsentRepository
        extends JpaRepository<SlackParticipantConsent, SlackParticipantConsent.Id> {
    String DECISION = """
        SELECT ingestion_opted_out, decided_at FROM slack.participant_consent
        WHERE workspace_id=:workspaceId AND slack_user_id=:subject AND slack_team_id=:teamId
        """;

    @Query(
            value = "SELECT EXISTS (SELECT 1 FROM (" + DECISION + ") choice WHERE ingestion_opted_out)",
            nativeQuery = true)
    boolean blocksIngestion(
            @Param("workspaceId") Long workspaceId,
            @Param("teamId") String slackTeamId,
            @Param("subject") String slackUserId);

    record OptOut(String slackUserId, Instant decidedAt) {}

    /** The people whose messages are excluded, most recent exclusion first, without an erased person. */
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackParticipantConsentRepository$OptOut(
            c.slackUserId, c.decidedAt)
        FROM SlackParticipantConsent c
        WHERE c.workspaceId = :workspaceId AND c.slackTeamId = :teamId AND c.ingestionOptedOut = TRUE
          AND FUNCTION('person_identity_erased', :serverId, c.slackUserId, c.slackTeamId) = FALSE
        ORDER BY c.decidedAt DESC
        """)
    List<OptOut> findOptOuts(
            @Param("workspaceId") long workspaceId, @Param("teamId") String teamId, @Param("serverId") long serverId);

    boolean existsByWorkspaceIdAndSlackTeamIdAndSlackUserIdAndDecidedAtAndIngestionOptedOutTrue(
            Long workspaceId, String slackTeamId, String slackUserId, Instant decidedAt);

    /** A later opt-in permits only new messages. It cannot restore an older copy awaiting erasure. */
    @Query(
            value = "SELECT EXISTS (SELECT 1 FROM (" + DECISION
                    + ") choice WHERE ingestion_opted_out OR decided_at > :requestedAt)",
            nativeQuery = true)
    boolean withholdsCopy(long workspaceId, String teamId, String subject, Instant requestedAt);

    /** Holds the decision even when the person has no consent row yet. */
    @Query(value = """
        SELECT 1 FROM (
            SELECT pg_advisory_xact_lock(hashtextextended(
                jsonb_build_array('slack-ingestion-consent', CAST(:workspaceId AS bigint), CAST(:teamId AS text), CAST(:slackUserId AS text))::text,
                0))
        ) locked
        """, nativeQuery = true)
    int lockDecision(
            @Param("workspaceId") long workspaceId,
            @Param("teamId") String teamId,
            @Param("slackUserId") String slackUserId);

    /**
     * Records a channel-message ingestion choice made at {@code decidedAt}, unless the same or a later choice is already stored.
     * Slack can deliver an action again after a later one, and an older choice must not undo it. An equal time identifies the
     * same action. Research eligibility is determined by the native-account consent ledger, not this row.
     *
     * @return 1 when this action changes the stored choice, 0 for the same or an older action
     */
    @Modifying
    @Transactional
    @Query(value = """
        INSERT INTO slack.participant_consent (workspace_id, slack_team_id, slack_user_id, ingestion_opted_out, decided_at)
        SELECT :workspaceId, :teamId, :slackUserId, :optedOut, :decidedAt
        WHERE btrim(:teamId) <> ''
        ON CONFLICT (workspace_id, slack_team_id, slack_user_id) DO UPDATE SET
            ingestion_opted_out = EXCLUDED.ingestion_opted_out,
            decided_at = EXCLUDED.decided_at
        WHERE participant_consent.decided_at < EXCLUDED.decided_at OR (
            participant_consent.decided_at = EXCLUDED.decided_at
            AND EXCLUDED.ingestion_opted_out AND NOT participant_consent.ingestion_opted_out)
        """, nativeQuery = true)
    int decide(
            @Param("workspaceId") long workspaceId,
            @Param("teamId") String teamId,
            @Param("slackUserId") String slackUserId,
            @Param("optedOut") boolean optedOut,
            @Param("decidedAt") Instant decidedAt);

    /** Workspace purge: delete every consent row for one workspace. */
    @Transactional(propagation = Propagation.MANDATORY)
    long deleteByWorkspaceId(Long workspaceId);
}
