package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.spi.ReviewAttemptNumber;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackProducer;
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
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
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
import tools.jackson.databind.node.JsonNodeFactory;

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
    private static final int TOKEN_BYTES = 32;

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
     * The run that leases this job. A job's run changes only when ended work goes on ({@code resumeFeedbackRepair}).
     */
    @RawObservationAccess.Metadata
    @Column(name = "run_id", nullable = false)
    private UUID runId;

    /**
     * The producer of the review's outcomes, copied from the review's pin when this job seals (ADR 0160). Null until a
     * seal chooses it, and for ever on a job that hands off to no producer, such as a trial. A row from before the
     * column could be null holds LEGACY, and holds no reason when its server did not know the pin. Decide what runs
     * with {@link #isLegacyProducer()}; report a choice only from a non-null value.
     */
    @Enumerated(EnumType.STRING)
    @Column(name = "feedback_producer", length = 16)
    private @Nullable FeedbackProducer feedbackProducer;

    /** Why the seal chose {@link #feedbackProducer}; null until a seal that knows the pin chooses. */
    @Enumerated(EnumType.STRING)
    @Column(name = "feedback_producer_reason", length = 32)
    private @Nullable FeedbackProducerReason feedbackProducerReason;

    /** Whether the legacy composition acts on this job: no seal has chosen a producer yet, or the seal chose LEGACY. */
    public boolean isLegacyProducer() {
        return feedbackProducer == null || feedbackProducer == FeedbackProducer.LEGACY;
    }

    /**
     * The model pool that last admitted this job's measurement. The pool counts its running measurements when it decides
     * whether to admit another (ReviewPoolAdmission). Null until a measurement is admitted.
     */
    @Column(name = "call_pool_id")
    private @Nullable Long callPoolId;

    /**
     * When a model pool first admitted this job's measurement. The provider outage window counts from here, so a review
     * that waited its turn for a busy pool keeps its whole window.
     */
    @Column(name = "admitted_at")
    private @Nullable Instant admittedAt;

    /**
     * The measuring run that handed this job on to its composition ({@link ReviewRunKind#continueToCompose}), kept as the
     * job's history and deleted with it. {@link ReviewJobRepository#handOffToRun} is its only writer, and the database
     * keeps it write-once.
     */
    @Setter(AccessLevel.NONE)
    @Column(name = "handed_off_run_id", insertable = false, updatable = false)
    private @Nullable UUID handedOffRunId;

    /**
     * The attempt of the last claim that took this job, from 0; -1 before the first ({@link ReviewRunKind#attempt} of
     * the claim's epoch). A new job says -1, and {@link ReviewJobRepository#lockForClaim} is the only writer after that.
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

    public static final String PLANNING_BUDGET = "planningBudgetTokens";
    static final String MEASUREMENT_STOP = "measurementStop";

    public static JsonNode programConfig(@Nullable JsonNode feedback) {
        var config = JsonNodeFactory.instance
                .objectNode()
                .put("programsOnly", true)
                .put(ReviewPoolAdmission.SESSION_LIMIT, 0)
                .put("timeoutSeconds", ReviewAttemptPreparation.timeoutSeconds(null));
        if (feedback != null) config.set("feedback", feedback);
        return config;
    }

    /** The feedback model stays out of dispatch and proxy routing until the measuring run ends. */
    public static @Nullable JsonNode feedbackConfig(JsonNode snapshot) {
        return withoutModel(snapshot) ? snapshot.get("feedback") : snapshot;
    }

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

    /**
     * How the measurement ended, when it did not complete and its admitted review was handed on. The composition ends
     * the job with it.
     */
    @Setter(AccessLevel.NONE)
    @Enumerated(EnumType.STRING)
    @Column(name = "measured_status", length = 20)
    private @Nullable MeasuredStatus measuredStatus;

    /** The error of that measurement, in the server's own words. */
    @Setter(AccessLevel.NONE)
    @ToString.Exclude
    @Column(name = "measured_error", columnDefinition = "text")
    @RawObservationAccess
    private @Nullable String measuredError;

    @Column(name = "exit_code")
    private @Nullable Integer exitCode;

    @ToString.Exclude
    @Column(name = "error_message", columnDefinition = "text")
    @RawObservationAccess
    private @Nullable String errorMessage;

    @Enumerated(EnumType.STRING)
    @Column(name = "cancellation_reason", length = 32)
    private @Nullable ReviewJobCancellationReason cancellationReason;

    /**
     * The job's current copy of the work, by its receipt. A new attempt of the job goes on with it while it may. {@link
     * de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceCaptures} writes it, in the transaction that publishes the copy.
     */
    @Setter(AccessLevel.NONE)
    @Column(name = "evidence_copy_id", insertable = false, updatable = false)
    private @Nullable UUID evidenceCopyId;

    @Column(name = "admission_attempt")
    private @Nullable Integer admissionAttempt;

    @Column(name = "admission_digest", length = 64)
    private @Nullable String admissionDigest;

    /**
     * The lease of the attempt's running scan call, so that one model call of a scan attempt runs at a time on any
     * server replica. Only the proxy's native queries write it.
     */
    @Column(name = "scan_call_lease")
    private @Nullable UUID scanCallLease;

    @Column(name = "scan_call_until")
    private @Nullable Instant scanCallUntil;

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

    public static String generateJobToken() {
        byte[] bytes = new byte[TOKEN_BYTES];
        SECURE_RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public static String computeTokenHash(String token) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("SHA-256 not available", error);
        }
    }

    /**
     * Whether the claim that runs {@code attempt} on this run holds the job: a holder may write for the job only while
     * this is true. It speaks about the job, not about the lease: the claim's lease may have expired, or its run may
     * have ended in a transaction that is not committed. Where a write needs a live lease, ask {@code AgentRuns} for it,
     * after the job.
     */
    public boolean isHeldBy(UUID runId, int attempt) {
        return isHeldBy(attempt) && this.runId.equals(runId);
    }

    /** {@link #isHeldBy(UUID, int)} for the claim itself. */
    public boolean isHeldBy(AgentRunFence claim) {
        return isHeldBy(claim.runId(), ReviewAttemptNumber.ofEpoch(claim.epoch()));
    }

    /**
     * {@link #isHeldBy(UUID, int)} for a caller that knows no run. The runs of a job continue one count of claims, so
     * two attempts of a job never have the same number.
     */
    public boolean isHeldBy(int attempt) {
        return status == ReviewJobStatus.RUNNING && this.attempt == attempt;
    }

    /**
     * Whether the job ended under the claim that ran {@code attempt} on this run, for what the attempt still releases or
     * reads after its end. Never true while the job waits: its next attempt then owns it.
     */
    public boolean endedUnder(UUID runId, int attempt) {
        boolean ended = status != ReviewJobStatus.QUEUED && status != ReviewJobStatus.RUNNING;
        return ended && this.attempt == attempt && this.runId.equals(runId);
    }

    /** Keeps an attempt's report in place of the earlier report, outcome and measurement's end. */
    public void keepReport(JsonNode report) {
        replaceOutput(report, null, null, null);
    }

    /** Keeps the report of a measurement that did not complete, with how it ended. */
    public void keepReport(JsonNode report, MeasuredStatus status, @Nullable String error) {
        replaceOutput(report, null, status, error);
    }

    /** Records why the job ends, in place of the report and the measurement's end. The caller ends the job. */
    public void dropReport(RefusalOutcome outcome) {
        replaceOutput(null, outcome, null, null);
    }

    /** An update of {@link ReviewJobRepository} that sets an outcome replaces the same four columns together. */
    private void replaceOutput(
            @Nullable JsonNode report,
            @Nullable RefusalOutcome outcome,
            @Nullable MeasuredStatus status,
            @Nullable String error) {
        this.output = report;
        this.outcome = outcome;
        this.measuredStatus = status;
        this.measuredError = error;
    }

    /** Keeps the report, the measurement and the admitted results when composition cannot record all its decisions. */
    public void markCompositionUnrecorded() {
        outcome = RefusalOutcome.COMPOSITION_UNCONFIRMED;
    }

    public boolean compositionUnrecorded() {
        return outcome == RefusalOutcome.COMPOSITION_UNCONFIRMED;
    }

    public AgentRunRef run() {
        return new AgentRunRef(runId, workspaceId);
    }

    /** The upgrade erased retained inputs from this job before it admitted any results. */
    public boolean inputsErased() {
        return capture != null && capture.path("inputsErased").asBoolean();
    }

    /** A claim starts the attempt. */
    public void start(Instant at) {
        move(ReviewJobStatus.RUNNING);
        startedAt = at;
        executionStartedAt = null;
    }

    /**
     * An admitted attempt that composes nothing and lost its run before it recorded its end. Its seal was its last step,
     * so the job completes, and settlement runs as after a composition.
     */
    public void completeHandedOff(Instant at) {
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
