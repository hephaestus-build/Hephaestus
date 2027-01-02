package de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent;

import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Insert-and-read-only access to the Slack channel consent-transition audit trail. The interface deliberately
 * extends the narrow {@link Repository} base (not {@code JpaRepository}) and exposes ONLY {@link #save} (append a
 * transition), workspace-scoped reads and {@link #deleteByWorkspaceId} for the removal of a whole workspace — no method
 * changes or deletes a single row, so the audit trail of a workspace cannot be rewritten.
 *
 * <p>Every read carries the {@code workspace_id} predicate the tenancy {@code StatementInspector} requires;
 * inserts are exempt (a row that already names its workspace cannot leak across tenants).
 */
@Transactional(readOnly = true)
public interface SlackChannelConsentEventRepository extends Repository<SlackChannelConsentEvent, Long> {
    /** What an announcement belongs to: a request to activate the channel, or to tell it who can read it. */
    @Query("SELECT e FROM SlackChannelConsentEvent e WHERE e.workspaceId=:workspaceId AND e.id=:requestId")
    Optional<SlackChannelConsentEvent> findRequest(
            @Param("workspaceId") long workspaceId, @Param("requestId") long requestId);

    @Query(
            "SELECT MAX(e.id) FROM SlackChannelConsentEvent e WHERE e.workspaceId=:workspaceId AND e.slackChannelId=:channelId AND e.toState=de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.ConsentState.ACTIVATING")
    @Nullable
    Long findLatestActivationRevision(@Param("workspaceId") long workspaceId, @Param("channelId") String channelId);

    @Query(
            "SELECT MIN(e.createdAt) FROM SlackChannelConsentEvent e WHERE e.workspaceId=:workspaceId AND e.slackChannelId=:channelId AND e.id>:setupRevision AND e.toState=de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.ConsentState.ACTIVATING")
    @Nullable
    Instant findFirstActivationTime(
            @Param("workspaceId") long workspaceId,
            @Param("channelId") String channelId,
            @Param("setupRevision") long setupRevision);

    /** Every activation request since the channel was last set up. Each can have posted an announcement. */
    @Query(
            "SELECT e.id FROM SlackChannelConsentEvent e WHERE e.workspaceId=:workspaceId AND e.slackChannelId=:channelId AND e.id>:setupRevision AND e.toState=de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.ConsentState.ACTIVATING")
    List<Long> findActivationRevisions(
            @Param("workspaceId") long workspaceId,
            @Param("channelId") String channelId,
            @Param("setupRevision") long setupRevision);

    @Query(
            "SELECT MAX(e.id) FROM SlackChannelConsentEvent e WHERE e.workspaceId=:workspaceId AND e.slackChannelId=:channelId AND e.toState IN (de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.ConsentState.PENDING, de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.ConsentState.REVOKED)")
    @Nullable
    Long findLatestSetupRevision(@Param("workspaceId") long workspaceId, @Param("channelId") String channelId);

    /**
     * Every entry about the notice for readers since the channel was last set up, oldest first. Each request can have
     * posted the notice.
     */
    @Query("SELECT e FROM SlackChannelConsentEvent e WHERE e.workspaceId=:workspaceId AND e.slackChannelId=:channelId"
            + " AND e.id>:setupRevision"
            + " AND e.fromState=de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.ConsentState.ACTIVE"
            + " AND e.toState=de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.ConsentState.ACTIVE"
            + " ORDER BY e.id")
    List<SlackChannelConsentEvent> findReadersNoticeEntries(
            @Param("workspaceId") long workspaceId,
            @Param("channelId") String channelId,
            @Param("setupRevision") long setupRevision);

    /** When an admin last asked Hephaestus to read the channel: the first activation, a retry or a resume. */
    @Query(
            "SELECT MAX(e.createdAt) FROM SlackChannelConsentEvent e WHERE e.workspaceId=:workspaceId AND e.slackChannelId=:channelId AND (e.toState=de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.ConsentState.ACTIVATING OR (e.fromState=de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.ConsentState.PAUSED AND e.toState=de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.ConsentState.ACTIVE))")
    @Nullable
    Instant findLatestReadRequestTime(@Param("workspaceId") long workspaceId, @Param("channelId") String channelId);

    /** When Hephaestus first started to read any channel of the workspace. Empty if it never read one. */
    @Query(
            "SELECT MIN(e.createdAt) FROM SlackChannelConsentEvent e WHERE e.workspaceId=:workspaceId AND e.toState=de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.ConsentState.ACTIVE")
    Optional<Instant> findFirstActiveTime(@Param("workspaceId") long workspaceId);

    boolean existsByWorkspaceIdAndSlackChannelIdAndToStateAndCreatedAtAfter(
            long workspaceId, String slackChannelId, SlackMonitoredChannel.ConsentState toState, Instant cutoff);

    /** Append one consent transition. Insert-only: the entity is {@code @Immutable}, so this never updates. */
    @Transactional
    SlackChannelConsentEvent save(SlackChannelConsentEvent event);

    /** The full transition history of one channel, oldest first — the admin audit listing. */
    List<SlackChannelConsentEvent> findByWorkspaceIdAndSlackChannelIdOrderByCreatedAtAscIdAsc(
            Long workspaceId, String slackChannelId);

    /** Only the removal of a workspace calls this. A disconnect keeps the history. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("DELETE FROM SlackChannelConsentEvent e WHERE e.workspaceId = :workspaceId")
    void deleteByWorkspaceId(@Param("workspaceId") long workspaceId);
}
