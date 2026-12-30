package de.tum.cit.aet.hephaestus.mentor.slack.domain;

import java.time.Instant;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/**
 * Scoped access to per-person Slack consent rows. Every read carries the {@code workspace_id} predicate the tenancy
 * {@code StatementInspector} requires; the upsert is an {@code INSERT … ON CONFLICT} (INSERTs are exempt — creating a
 * row that already names its workspace cannot leak across tenants).
 */
public interface SlackParticipantConsentRepository
        extends JpaRepository<SlackParticipantConsent, SlackParticipantConsent.Id> {
    // A blank team is a refusal carried through the upgrade. Only a later choice for the exact team overrides it.
    String DECISION = """
        SELECT ingestion_opted_out, decided_at FROM slack_participant_consent
        WHERE workspace_id=:workspaceId AND slack_user_id=:subject AND slack_team_id IN ('', :teamId)
        ORDER BY decided_at DESC, ingestion_opted_out DESC LIMIT 1
        """;

    @Query(
            value = "SELECT EXISTS (SELECT 1 FROM (" + DECISION + ") choice WHERE ingestion_opted_out)",
            nativeQuery = true)
    boolean blocksIngestion(
            @Param("workspaceId") Long workspaceId,
            @Param("teamId") String slackTeamId,
            @Param("subject") String slackUserId);

    /** The people who opted out in a workspace, the latest first. */
    List<SlackParticipantConsent> findByWorkspaceIdAndSlackTeamIdAndIngestionOptedOutTrueOrderByDecidedAtDesc(
            Long workspaceId, String teamId);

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
        INSERT INTO slack_participant_consent (workspace_id, slack_team_id, slack_user_id, ingestion_opted_out, decided_at)
        SELECT :workspaceId, :teamId, :slackUserId, :optedOut, :decidedAt
        WHERE :teamId <> '' AND NOT EXISTS (
            SELECT 1 FROM slack_participant_consent old WHERE old.workspace_id=:workspaceId
              AND old.slack_team_id='' AND old.slack_user_id=:slackUserId AND old.decided_at >= :decidedAt)
        ON CONFLICT (workspace_id, slack_team_id, slack_user_id) DO UPDATE SET
            ingestion_opted_out = EXCLUDED.ingestion_opted_out,
            decided_at = EXCLUDED.decided_at
        WHERE slack_participant_consent.decided_at < EXCLUDED.decided_at OR (
            slack_participant_consent.decided_at = EXCLUDED.decided_at
            AND EXCLUDED.ingestion_opted_out AND NOT slack_participant_consent.ingestion_opted_out)
        """, nativeQuery = true)
    int decide(
            @Param("workspaceId") long workspaceId,
            @Param("teamId") String teamId,
            @Param("slackUserId") String slackUserId,
            @Param("optedOut") boolean optedOut,
            @Param("decidedAt") Instant decidedAt);

    /** Workspace purge: delete every consent row for one workspace. */
    long deleteByWorkspaceId(Long workspaceId);
}
