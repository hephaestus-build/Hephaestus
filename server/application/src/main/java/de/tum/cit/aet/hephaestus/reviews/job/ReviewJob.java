package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.spi.ReviewAttemptNumber;
import de.tum.cit.aet.hephaestus.reviews.spi.ProcessingStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.RawObservationAccess;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

@Entity
@RawObservationAccess
@Table(
        name = "review_job",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_review_job_workspace",
                    columnNames = {"id", "workspace_id"}),
            // A run belongs to one workspace, so this keeps one job per run; it also indexes the run's foreign key.
            @UniqueConstraint(
                    name = "uk_review_job_run",
                    columnNames = {"run_id", "workspace_id"}),
            // A job hands off at most once, and the same index serves the handed-off run's foreign key.
            @UniqueConstraint(
                    name = "uk_review_job_handed_off_run",
                    columnNames = {"handed_off_run_id", "workspace_id"})
        },
        // The admission of a review counts its pool's running measurements while it holds the pool's lock.
        indexes = @Index(name = "idx_review_job_call_pool_status", columnList = "call_pool_id, status"))
@Getter
@Setter
@NoArgsConstructor
@ToString
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
public class ReviewJob {
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    @RawObservationAccess.Metadata
    @Id
    @EqualsAndHashCode.Include
    @Column(name = "id", nullable = false)
    private UUID id;

    @RawObservationAccess.Metadata
    @Column(name = "review_id", nullable = false)
    private UUID reviewId;

    @RawObservationAccess.Metadata
    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    /** Changed only by the named transitions below and by the guarded updates of {@link ReviewJobRepository}. */
    @RawObservationAccess.Metadata
    @Setter(AccessLevel.NONE)
    @Enumerated(EnumType.STRING)
    @ColumnDefault("'QUEUED'")
    @Column(name = "status", nullable = false, length = 20)
    private ReviewJobStatus status = ReviewJobStatus.QUEUED;

    /**
     * The run that leases this job. A job's run changes only when a new run continues the ended one.
     */
    @RawObservationAccess.Metadata
    @Column(name = "run_id", nullable = false)
    private UUID runId;

    /**
     * The model pool that last admitted this job's measurement. Null when no measurement was admitted.
     */
    @Column(name = "call_pool_id")
    private @Nullable Long callPoolId;

    /**
     * When a model pool first admitted this job's measurement. The provider outage window counts from here, so a review
     * that waited its turn for a busy pool keeps its whole window.
     */
    @Column(name = "admitted_at")
    private @Nullable Instant admittedAt;

    /** The first run of a job that handed off before feedback was written in the review. Retention deletes both runs. */
    @Setter(AccessLevel.NONE)
    @Column(name = "handed_off_run_id", insertable = false, updatable = false)
    private @Nullable UUID handedOffRunId;

    /**
     * The attempt of the last claim that took this job, from 0; -1 before the first ({@code
     * ReviewAttemptNumber#ofEpoch} of the claim's epoch).
     * A job that waits keeps the number of the attempt that no longer holds it, so the number alone never says who may
     * write: {@link #isHeldBy} does.
     */
    @RawObservationAccess.Metadata
    @Setter(AccessLevel.NONE)
    @ColumnDefault("-1")
    @Column(name = "attempt", nullable = false, updatable = false)
    private int attempt = -1;

    @RawObservationAccess.Metadata
    @Enumerated(EnumType.STRING)
    @ColumnDefault("'NONE'")
    @Column(name = "processing_status", nullable = false, length = 16)
    private ProcessingStatus processingStatus = ProcessingStatus.NONE;

    @Column(name = "submitted_at", nullable = false, updatable = false)
    private Instant submittedAt;

    @Column(name = "trace_id", nullable = false, length = 32)
    private String traceId;

    @RawObservationAccess.Metadata
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "input", nullable = false, columnDefinition = "jsonb")
    private ReviewJobInput input;

    @JdbcTypeCode(SqlTypes.JSON)
    @ToString.Exclude
    @Column(name = "config_snapshot", nullable = false, columnDefinition = "jsonb")
    private JsonNode configSnapshot;

    /** Only the explicit marker counts. A damaged or older model snapshot still needs model admission. */
    public static boolean withoutModel(JsonNode snapshot) {
        return snapshot != null
                && !snapshot.has("model")
                && snapshot.path("programsOnly").isBoolean()
                && snapshot.path("programsOnly").asBoolean();
    }

    @JdbcTypeCode(SqlTypes.JSON)
    @ToString.Exclude
    @Column(name = "capture", columnDefinition = "jsonb")
    @RawObservationAccess
    private @Nullable JsonNode capture;

    /** An attempt's report, a note that it could not be stored, or the details of a refusal. */
    @Setter(AccessLevel.NONE)
    @JdbcTypeCode(SqlTypes.JSON)
    @ToString.Exclude
    @Column(name = "output", columnDefinition = "jsonb")
    @RawObservationAccess
    private @Nullable JsonNode output;

    /** Why the job ended when its status does not say it. Settlement reads it; retention clears it with the output. */
    @Setter(AccessLevel.NONE)
    @Enumerated(EnumType.STRING)
    @Column(name = "outcome", length = 32)
    private @Nullable RefusalOutcome outcome;

    @ToString.Exclude
    @Column(name = "error_message", columnDefinition = "text")
    @RawObservationAccess
    private @Nullable String errorMessage;

    @Enumerated(EnumType.STRING)
    @Column(name = "cancellation_reason", length = 32)
    private @Nullable ReviewJobCancellationReason cancellationReason;

    /**
     * The job's current copy of the work, by its receipt. Only earlier releases wrote it.
     */
    @Setter(AccessLevel.NONE)
    @Column(name = "evidence_copy_id", insertable = false, updatable = false)
    private @Nullable UUID evidenceCopyId;

    @Column(name = "admission_attempt")
    private @Nullable Integer admissionAttempt;

    @Column(name = "admission_digest", length = 64)
    private @Nullable String admissionDigest;

    @RawObservationAccess.Metadata
    @Column(name = "started_at")
    private @Nullable Instant startedAt;

    @Column(name = "execution_started_at")
    private @Nullable Instant executionStartedAt;

    @RawObservationAccess.Metadata
    @Column(name = "completed_at")
    private @Nullable Instant completedAt;

    @PrePersist
    public void prePersist() {
        if (id == null) id = UUID.randomUUID();
        if (traceId == null) traceId = UUID.randomUUID().toString().replace("-", "");
        if (submittedAt == null) submittedAt = Instant.now();
        Objects.requireNonNull(reviewId, "reviewId");
        Objects.requireNonNull(runId, "runId");
        Objects.requireNonNull(input, "input");
        Objects.requireNonNull(configSnapshot, "configSnapshot");
        if (workspaceId <= 0) throw new IllegalArgumentException("Workspace id must be positive");
        if (input.assignments().stream().anyMatch(assignment -> !reviewId.equals(assignment.reviewId()))) {
            throw new IllegalArgumentException("Job assignments belong to another review");
        }
    }

    public AgentRunRef run() {
        return new AgentRunRef(runId, workspaceId);
    }

    /** A claim starts the attempt. */
    public void start(Instant at) {
        move(ReviewJobStatus.RUNNING);
        startedAt = at;
        executionStartedAt = null;
    }

    /** Completes the review and schedules settlement. */
    public void complete(Instant at) {
        if (status == ReviewJobStatus.QUEUED) {
            move(ReviewJobStatus.RUNNING);
            startedAt = at;
        }
        move(ReviewJobStatus.COMPLETED);
        completedAt = at;
        processingStatus = ProcessingStatus.PENDING;
    }

    /** The attempt ended without running: the caller records why, as a message or an outcome. */
    public void fail(Instant at) {
        move(ReviewJobStatus.FAILED);
        completedAt = at;
    }

    public void cancel(ReviewJobCancellationReason reason, String message, Instant at) {
        move(ReviewJobStatus.CANCELLED);
        cancellationReason = reason;
        errorMessage = message;
        completedAt = at;
    }

    private void move(ReviewJobStatus next) {
        if (!status.canTransitionTo(next))
            throw new IllegalStateException("A " + status + " review job cannot become " + next + ".");
        status = next;
    }
}
