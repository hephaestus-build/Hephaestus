package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

/**
 * A Slack thread aggregate (root message + its replies) keyed by {@code slack_thread_ts}. Workspace-scoped
 * (scalar {@code workspaceId}); loosely coupled to {@link SlackMessage} by {@code (workspaceId, connectionId, slackTeamId, slackChannelId, slackThreadTs)}
 * rather than a hard FK, so message ingestion and thread bookkeeping stay independently idempotent.
 */
@Entity
@Table(
        name = "thread",
        schema = "slack",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_slack_thread_tenant",
                    columnNames = {"id", "workspace_id"}),
            @UniqueConstraint(
                    name = "uk_slack_thread",
                    columnNames = {
                        "workspace_id",
                        "connection_id",
                        "slack_team_id",
                        "slack_channel_id",
                        "slack_thread_ts"
                    })
        })
@Getter
@Setter
@NoArgsConstructor
public class SlackThread {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "item_id", updatable = false, nullable = false)
    private long itemId;

    @Column(name = "workspace_id", nullable = false)
    private Long workspaceId;

    /** An unproven import is never reassigned when the workspace reconnects. */
    @Column(name = "connection_id", updatable = false)
    private @Nullable Long connectionId;

    /** A thread without evidence of its original team remains unavailable. */
    @Column(name = "slack_team_id", length = 32)
    private @Nullable String slackTeamId;

    @Column(name = "slack_channel_id", nullable = false, length = 32)
    private String slackChannelId;

    @Column(name = "slack_thread_ts", nullable = false, length = 32)
    private String slackThreadTs;

    @Column(name = "first_ts", length = 32)
    private @Nullable String firstTs;

    @Column(name = "last_ts", length = 32)
    private @Nullable String lastTs;

    @Column(name = "message_count", nullable = false)
    @ColumnDefault("0")
    private int messageCount = 0;

    /** Conversation review watermark: the Slack {@code ts} through which this thread was last analysed. */
    @Column(name = "last_reviewed_ts", length = 32)
    private @Nullable String lastReviewedTs;

    /**
     * Resolved participant member ids for the conversation-context participant firewall ({@code bigint[]}; a GIN index
     * backs the {@code = ANY(...)} membership lookup, which stays a native query because Postgres array membership
     * has no portable JPQL form). {@code NOT NULL DEFAULT '{}'} — never null, empty until participants resolve.
     */
    @Column(name = "participant_account_ids", nullable = false)
    @JdbcTypeCode(SqlTypes.ARRAY)
    @ColumnDefault("'{}'::bigint[]")
    private long[] participantAccountIds = new long[0];

    /** Whether Slack has a reply that is not stored, such as one of a guest or an app. Null if it is not known. */
    @Column(name = "has_unstored_reply")
    private @Nullable Boolean hasUnstoredReply;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
}
