package de.tum.cit.aet.hephaestus.mentor.integrations.slack.domain;

import de.tum.cit.aet.hephaestus.workspaces.resource.ResourceReaders;
import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.CreationTimestamp;
import org.jspecify.annotations.Nullable;

/**
 * A Slack channel the workspace has allow-listed for monitoring. The consent lifecycle rides a dedicated
 * state column on the allow-list row rather than a separate table. Workspace-scoped (scalar {@code workspaceId});
 * ingestion only flows for a channel whose {@link ConsentState} is {@code ACTIVE} — enforced by the message
 * handler, not by this row's mere presence.
 */
@Entity
@Table(
        name = "slack_monitored_channel",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_slack_monitor_source",
                    columnNames = {"workspace_id", "connection_id", "slack_team_id", "slack_channel_id"}),
            @UniqueConstraint(
                    name = "uk_slack_monitored_channel",
                    columnNames = {"workspace_id", "slack_channel_id"})
        })
@Getter
@Setter
@NoArgsConstructor
public class SlackMonitoredChannel {

    /**
     * Values of {@code chk_slack_monitored_channel_consent}. {@code SlackChannelConsentService} owns
     * transitions and announcement confirmation.
     */
    public enum ConsentState {
        PENDING,
        ACTIVATING,
        ACTIVE,
        FAILED,
        PAUSED,
        REVOKED,
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "workspace_id", nullable = false)
    private Long workspaceId;

    /** Missing on old selections whose importing connection cannot be proved. */
    @Column(name = "connection_id", updatable = false)
    private @Nullable Long connectionId;

    /** An invalidation must beat an in-flight history page, even for a message that has no stored details yet. */
    @Column(name = "details_generation", nullable = false, updatable = false)
    @ColumnDefault("0")
    private long detailsGeneration;

    @Column(name = "slack_team_id", nullable = false, length = 32)
    private String slackTeamId;

    @Column(name = "slack_channel_id", nullable = false, length = 32)
    private String slackChannelId;

    @Column(name = "channel_name", length = 256)
    private @Nullable String channelName;

    @Enumerated(EnumType.STRING)
    @Column(name = "consent_state", nullable = false, length = 16)
    @ColumnDefault("'PENDING'")
    private ConsentState consentState = ConsentState.PENDING;

    /** The opaque announcement marker of this setup; explicit retries reuse it. */
    @Column(name = "consent_announcement_id")
    private @Nullable UUID consentAnnouncementId;

    @Column(name = "consent_announced_at")
    private @Nullable Instant consentAnnouncedAt;

    /** Start of the current monitoring period; completed reconciliation windows do not advance it. */
    @Column(name = "ingest_after")
    private @Nullable Instant ingestAfter;

    /**
     * Reconciliation floor: activation starts it one retention window back and resume at the resume instant, then each completed
     * history-sync window advances it. Kept as the exact Slack ts string so it composes with the lexicographic
     * comparisons used by the forward-only gate and the retention sweep.
     */
    @Column(name = "last_history_synced_ts", length = 32)
    private @Nullable String lastHistorySyncedTs;

    /**
     * The stored history up to this Slack ts may be incomplete: the first read after activation has not completed, a
     * backfill needed more than one run's request budget, or monitoring was paused. A thread that started at or before
     * it is captured as partial, never as a whole conversation.
     */
    @Column(name = "history_gap_ts", length = 32)
    private @Nullable String historyGapTs;

    /** When the last history-sync window completed or failed; drives staleness-first ordering under a request budget. */
    @Column(name = "history_synced_at")
    private @Nullable Instant historySyncedAt;

    /**
     * Where the check of older stored messages for deletions stopped in its current pass: the start of the last UTC
     * day it compared. Null when the next pass starts again at the watermark.
     */
    @Column(name = "history_check_cursor_ts", length = 32)
    private @Nullable String historyCheckCursorTs;

    /**
     * When the check of older stored messages last finished a full pass, or gave way after a failure; orders channels
     * stalest first.
     */
    @Column(name = "history_checked_at")
    private @Nullable Instant historyCheckedAt;

    /** Who on the provider can see this resource, as far as Hephaestus has proven it. */
    @Embedded
    @Setter(AccessLevel.NONE)
    private ResourceReaders readers = new ResourceReaders();

    @Column(name = "last_sync_error", length = 2048)
    private @Nullable String lastSyncError;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
}
