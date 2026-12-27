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
 * One try of a step of a review program. The database lets one try of a path run at a time, and one succeed for each copy
 * of the work. Its coordinates are values: only the job owns the row and takes it away.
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
                        name = "uk_review_step_try",
                        columnNames = {"job_id", "workspace_id", "path", "try_number"}))
@Getter
@NoArgsConstructor
public class ReviewStep {
    @Id
    private UUID id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Column(name = "job_id", nullable = false)
    private UUID jobId;

    /** {@link ReviewStepPath}. */
    @Column(nullable = false, length = ReviewStepLimits.PATH)
    private String path;

    @Column(name = "try_number", nullable = false)
    private int tryNumber;

    @Column(name = "parent_path", length = ReviewStepLimits.PATH)
    private @Nullable String parentPath;

    /** A fixed word of the package, never made from the work: it stays as long as the row. */
    @Column(nullable = false, length = ReviewStepLimits.NAME)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private ReviewStepKind kind;

    /** The {@code person_evidence_copy} that the job read by then: a success counts only for the same copy. */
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

    /** Over the workflow, the input and the outputs of {@link #dependsOn}: a success counts only for the same one. */
    @Column(name = "input_digest", nullable = false, length = 64)
    private String inputDigest;

    @Column(name = "output_digest", length = 64)
    private @Nullable String outputDigest;

    /** The paths of the steps that this one rests on. */
    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "depends_on", nullable = false, columnDefinition = "text[]")
    private String[] dependsOn;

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
