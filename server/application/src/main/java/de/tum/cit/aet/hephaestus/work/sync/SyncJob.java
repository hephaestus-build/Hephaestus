package de.tum.cit.aet.hephaestus.work.sync;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import jakarta.persistence.CheckConstraint;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.SourceType;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

/**
 * One row per meaningful sync pass: {@link SyncJobType#INITIAL}, {@link SyncJobType#RECONCILIATION},
 * or {@link SyncJobType#BACKFILL}. Deliberately does NOT record the 60s-tick scheduler slices most
 * integrations run internally — those advance resource-level watermarks directly and would be pure
 * noise here.
 *
 * <p>Small, mutable row: {@link #status} + coarse {@link #itemsProcessed}/{@link #itemsTotal} +
 * free-form {@link #progress} JSONB + {@link #errorSummary}. The full execution template (creation,
 * one-active-job guard, lease heartbeat, zombie reaping, retention) lives in {@link SyncJobService} —
 * this class is intentionally a thin record, not a state machine.
 *
 * <p>Retention: only the newest 50 rows per connection are kept (pruned by {@link SyncJobService}
 * after execution); this is a live-operations dashboard, not an audit trail.
 */
@Entity
// DynamicUpdate: emit UPDATEs with only the dirtied columns so a progress/heartbeat/completion write
// (which never touches cancel_requested) can't rewrite a stale snapshot's flag over a concurrently
// requested cancel. Only the guarded markCancelRequested and closeActiveJob queries write the flag.
@DynamicUpdate
@Table(
        name = "sync_job",
        check =
                @CheckConstraint(
                        name = "ck_sync_job_kind",
                        constraint = "kind COLLATE \"C\" ~ '^[A-Z][A-Z0-9_]{0,15}$'"),
        indexes = {
            @Index(name = "ix_sync_job_connection_created", columnList = "connection_id, created_at DESC"),
            @Index(name = "ix_sync_job_workspace_connection", columnList = "workspace_id, connection_id")
        })
@Getter
@Setter
@NoArgsConstructor
public class SyncJob {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private @Nullable Long id;

    @Column(name = "workspace_id", nullable = false, updatable = false)
    private long workspaceId;

    // The composite foreign key also checks that this connection belongs to workspaceId.
    @Column(name = "connection_id", nullable = false, updatable = false)
    private long connectionId;

    /** Recorded at admission so that history needs no connection lookup. */
    @Column(nullable = false, length = 48)
    private IntegrationKind kind;

    @Enumerated(EnumType.STRING)
    @Column(name = "type", nullable = false, length = 32)
    private SyncJobType type;

    // Column named trigger_source, not "trigger" — TRIGGER is a SQL keyword; safer to sidestep it
    // entirely rather than rely on every dialect/tool agreeing it's non-reserved.
    @Enumerated(EnumType.STRING)
    @Column(name = "trigger_source", nullable = false, length = 32)
    private SyncJobTrigger trigger;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    @ColumnDefault("'PENDING'")
    private SyncJobStatus status = SyncJobStatus.PENDING;

    @Column(name = "cancel_requested", nullable = false)
    @ColumnDefault("false")
    private boolean cancelRequested = false;

    @Column(name = "started_at")
    @Nullable
    private Instant startedAt;

    @Column(name = "finished_at")
    @Nullable
    private Instant finishedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    @CreationTimestamp(source = SourceType.DB)
    private @Nullable Instant createdAt;

    /**
     * The hold of the server that runs the job: a new value at each claim, so it names the claim and not the server.
     * Only its holder reports progress, stores a page of the job ({@link SyncRunFence}) and ends the job.
     */
    @Column(name = "held_by")
    @Nullable
    private UUID heldBy;

    /** How often a server disappeared while it held the job. */
    @Column(name = "lost", nullable = false)
    @ColumnDefault("0")
    private int lost;

    /** Whether a source was added while the job ran. {@link SyncRuns} then asks for a read of the waiting sources. */
    @Column(name = "again", nullable = false)
    @ColumnDefault("false")
    private boolean again;

    /**
     * Lease heartbeat, touched every 60s by {@link SyncJobService} for every registered
     * in-JVM handle while the job is RUNNING. A job that goes back to wait keeps the time of that change here. NOT updated by progress calls — GitHub rate-limit
     * waits can run up to ~1h and Slack replays run for hours at a throttled rate, so progress is not
     * a reliable liveness signal.
     */
    @Column(name = "heartbeat_at")
    @Nullable
    private Instant heartbeatAt;

    @Column(name = "items_processed")
    @Nullable
    private Integer itemsProcessed;

    @Column(name = "items_total")
    @Nullable
    private Integer itemsTotal;

    /** Per-phase counters, integration-specific shape, e.g. {@code {"repositories": {"done": 4, "total": 12}}}. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "progress", columnDefinition = "jsonb")
    @Nullable
    private Map<String, Object> progress;

    /** Truncated to 2000 chars by {@link SyncJobService} before persisting. */
    @Column(name = "error_summary", columnDefinition = "TEXT")
    @Nullable
    private String errorSummary;

    @Column(name = "triggered_by_account_id")
    @Nullable
    private Long triggeredByAccountId;

    public SyncJob(
            long workspaceId,
            long connectionId,
            IntegrationKind kind,
            SyncJobType type,
            SyncJobTrigger trigger,
            @Nullable Long triggeredByAccountId) {
        this.workspaceId = workspaceId;
        this.connectionId = connectionId;
        kind.requireDeclared();
        this.kind = kind;
        this.type = type;
        this.trigger = trigger;
        this.triggeredByAccountId = triggeredByAccountId;
    }

    public Long getId() {
        return Objects.requireNonNull(id, "Sync job has not been persisted");
    }

    public Instant getCreatedAt() {
        return Objects.requireNonNull(createdAt, "Sync job has not been persisted");
    }
}
