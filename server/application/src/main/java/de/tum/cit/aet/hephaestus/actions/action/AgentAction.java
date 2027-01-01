package de.tum.cit.aet.hephaestus.actions.action;

import de.tum.cit.aet.hephaestus.actions.spi.FeedbackSendAction;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.GeneratedColumn;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * One effect on the outside world and the state of its delivery. The mapping states the schema; every write is a
 * compare-and-set in {@link ActionStore}, so nothing changes a row through this entity.
 *
 * <p>An action keeps its {@code payload} only while it can still run: the payload is cleared when the action ends, and
 * the erasure of the person it addresses deletes the action.
 */
@Entity
@Table(
        name = "agent_action",
        uniqueConstraints = {
            @UniqueConstraint(name = "uk_agent_action_idempotency_key", columnNames = "idempotency_key"),
            @UniqueConstraint(
                    name = "uk_agent_action_delivery_key",
                    columnNames = {"workspace_id", "delivery_key"})
        },
        indexes = {
            @Index(name = "idx_agent_action_item", columnList = "workspace_id,connection_id,item_id"),
            @Index(name = "idx_agent_action_lane", columnList = "lane_key, id"),
            @Index(name = "idx_agent_action_subject_account", columnList = "subject_account_id")
        })
@Getter
@NoArgsConstructor
public class AgentAction {

    /** Time ordered, so the order of ids is the order of a lane. */
    @Id
    @Column(name = "id", nullable = false, columnDefinition = "UUID")
    private UUID id;

    /** NULL only for an {@link ActionKind#instanceLevel()} kind, such as an email to an account. */
    @Column(name = "workspace_id")
    private @Nullable Long workspaceId;

    /** The name of the {@link ActionKind}. */
    @Column(name = "kind", nullable = false, length = ActionKind.MAX_NAME_LENGTH)
    private String kind;

    /** What an action does whose kind {@link ActionKind#hasOperation()}; NULL for every other kind. */
    @Enumerated(EnumType.STRING)
    @Column(name = "operation", length = 16)
    private @Nullable FeedbackSendAction operation;

    /** Actions with the same key run one at a time, in the order they were enqueued. */
    @Column(name = "lane_key", nullable = false, length = 255)
    private String laneKey;

    /** Enqueuing the same effect twice yields one action. */
    @Column(name = "idempotency_key", nullable = false, length = 255)
    private String idempotencyKey;

    /** The stable key recorded by a provider that supports readback. */
    @Column(name = "delivery_key", nullable = false, columnDefinition = "TEXT", updatable = false)
    private String deliveryKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false, length = 16)
    private ActionState state;

    /** What the action wants at the provider. */
    @Enumerated(EnumType.STRING)
    @Column(name = "wanted", nullable = false, length = 16)
    private Wanted wanted;

    /** Rises when the effect is enqueued again after it ended ({@link ActionRevisions#enqueueAgain}). */
    @ColumnDefault("1")
    @Column(name = "wanted_revision", nullable = false)
    private int wantedRevision;

    /** What Hephaestus knows about the effect at the provider, also from an earlier revision. */
    @Enumerated(EnumType.STRING)
    @Column(name = "seen", nullable = false, length = 16)
    private Seen seen;

    /** Why an empty Slack history can no longer authorize another post. */
    @Column(name = "slack_retry_block", length = 16)
    private @Nullable String slackRetryBlock;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "payload", columnDefinition = "jsonb")
    private @Nullable JsonNode payload;

    /** The account the effect addresses; the erasure of that account deletes the action. */
    @Column(name = "subject_account_id")
    private @Nullable Long subjectAccountId;

    /** The addressed provider identity, retained for erasure after the delivery payload has been cleared. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "native_recipient", columnDefinition = "jsonb")
    private @Nullable JsonNode nativeRecipient;

    @ColumnDefault("0")
    @Column(name = "attempts", nullable = false)
    private int attempts;

    @Column(name = "max_attempts", nullable = false)
    private int maxAttempts;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    /**
     * An action that has not started by then, or whose attempt lost its lease before any write, ends {@link
     * ActionStopReason#EXPIRED}.
     */
    @Column(name = "expires_at")
    private @Nullable Instant expiresAt;

    /** Rises with every claim. A write that names an older epoch changes nothing. */
    @ColumnDefault("0")
    @Column(name = "lease_epoch", nullable = false)
    private long leaseEpoch;

    @Column(name = "leased_until")
    private @Nullable Instant leasedUntil;

    /** Set, under the lease, just before the provider call: from then on a write may exist. */
    @Column(name = "write_started_at")
    private @Nullable Instant writeStartedAt;

    /** Immutable source references outlive the delivery text, including for an unconfirmed action. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "action_source", columnDefinition = "jsonb")
    private @Nullable JsonNode actionSource;

    // Only pending publications depend on the selection. Receipts and withdrawals must survive its deletion.
    private static final String PENDING =
            "CASE WHEN kind='INTEGRATION' AND ended_at IS NULL AND action_source #>> '{source,undo}'='false' THEN ";

    @GeneratedColumn(PENDING + "CAST(action_source #>> '{source,owner,connection}' AS bigint) END")
    @Column(name = "connection_id", insertable = false, updatable = false)
    private @Nullable Long connectionId;

    @GeneratedColumn(PENDING + "CAST(action_source #>> '{source,item}' AS bigint) END")
    @Column(name = "item_id", insertable = false, updatable = false)
    private @Nullable Long itemId;

    @GeneratedColumn(PENDING + "CAST(action_source #>> '{source,targetAccount}' AS bigint) END")
    @Column(name = "target_account_id", insertable = false, updatable = false)
    private @Nullable Long targetAccountId;

    /** The provider's name for the effect, such as a Message-ID or a comment id. */
    @Column(name = "readback_ref", columnDefinition = "text")
    private @Nullable String readbackRef;

    @Enumerated(EnumType.STRING)
    @Column(name = "uncertainty_resolution", length = 16)
    private @Nullable UncertaintyResolution uncertaintyResolution;

    @Enumerated(EnumType.STRING)
    @Column(name = "stop_reason", length = 32)
    private @Nullable ActionStopReason stopReason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "ended_at")
    private @Nullable Instant endedAt;

    /** When an email named the step that the removal of a report's issue left ({@link IssueRemovals#announce}). */
    @Column(name = "announced_at")
    private @Nullable Instant announcedAt;

    /** When a restore found this action live; set together with {@link #restoreOutcome}. */
    @Column(name = "restore_barrier_at")
    private @Nullable Instant restoreBarrierAt;

    /** What the restore check proved about this action, such as {@code PENDING} or {@code FOUND}. */
    @Column(name = "restore_outcome", length = 16)
    private @Nullable String restoreOutcome;

    /** The reason a restore check ended as unprovable. */
    @Column(name = "restore_reason", columnDefinition = "TEXT")
    private @Nullable String restoreReason;

    /** A pending restore check is due from then on. */
    @Column(name = "check_after")
    private @Nullable Instant checkAfter;

    /** The lease of the replica that runs the restore check, with its token. */
    @Column(name = "check_leased_until")
    private @Nullable Instant checkLeasedUntil;

    @Column(name = "check_token", columnDefinition = "UUID")
    private @Nullable UUID checkToken;

    @ColumnDefault("0")
    @Column(name = "checks", nullable = false)
    private int checks;
}
