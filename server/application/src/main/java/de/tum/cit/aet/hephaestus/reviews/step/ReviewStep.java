package de.tum.cit.aet.hephaestus.reviews.step;

import de.tum.cit.aet.hephaestus.reviews.spi.RawObservationAccess;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * One place of a review program. An attempt that comes to the place again starts the row again, unless it holds the output
 * of a model step that can count. Its coordinates are values: only the job owns the row and takes it away.
 *
 * <p>The contents can quote the work, so they go earlier than the row. {@code content} is null once they are gone, and
 * {@code content_bytes} then still tells that there were some. Written and read with SQL only.
 */
@Entity
@RawObservationAccess
@Table(
        name = "review_step",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uk_review_step_path",
                        columnNames = {"job_id", "workspace_id", "path"}))
@Getter
@NoArgsConstructor
public class ReviewStep {
    @Id
    private UUID id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Column(name = "job_id", nullable = false)
    private UUID jobId;

    /** {@link ReviewStepPath}. Its words come from the package, never from the work: it stays as long as the row. */
    @Column(nullable = false, length = ReviewStepLimits.PATH)
    private String path;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private ReviewStepKind kind;

    /** The {@code person_evidence_copy} that the job read by then: an output counts only for the same copy. */
    @Column(name = "evidence_copy_id", nullable = false)
    private UUID evidenceCopyId;

    @Column(name = "job_attempt", nullable = false)
    private int jobAttempt;

    @Column(name = "run_id", nullable = false)
    private UUID runId;

    @Column(name = "lease_epoch", nullable = false)
    private int leaseEpoch;

    @Column(name = "workflow_digest", nullable = false, length = 64)
    private String workflowDigest;

    /** Over all that the program gives to a model step: an output counts only for the same input. */
    @Column(name = "input_digest", nullable = false, length = 64)
    private String inputDigest;

    /** How many claims lost this step with a model call that has no measurement, in this copy of the work. */
    @Column(name = "lost_calls", nullable = false)
    private int lostCalls;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private ReviewStepStatus status;

    @Enumerated(EnumType.STRING)
    @Column(length = 32)
    private @Nullable ReviewStepReason reason;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    @Column(name = "ended_at")
    private @Nullable Instant endedAt;

    /** The readable loop key as {@code key}, the {@code output} and the masked {@code error}. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private @Nullable JsonNode content;

    @Column(name = "content_bytes", nullable = false)
    private int contentBytes;
}
