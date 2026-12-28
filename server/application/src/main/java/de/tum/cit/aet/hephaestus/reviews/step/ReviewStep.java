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

/** A journal call. The job owns the row, and its contents can expire before it. */
@Entity
@RawObservationAccess
@Table(
        name = "review_step",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_review_step_key",
                    columnNames = {"job_id", "workspace_id", "evidence_copy_id", "call_key"}),
            @UniqueConstraint(
                    name = "uk_review_step_parent",
                    columnNames = {"job_id", "workspace_id", "evidence_copy_id", "id"})
        })
@Getter
@NoArgsConstructor
public class ReviewStep {
    @Id
    private UUID id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Column(name = "job_id", nullable = false)
    private UUID jobId;

    @Column(name = "call_key", nullable = false, length = 64)
    private String callKey;

    @Column(name = "input_digest", nullable = false, length = 64)
    private String inputDigest;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private ReviewStepKind kind;

    @Column(name = "parent_id")
    private @Nullable UUID parentId;

    /** Private until feedback can open these calls. Reviews deletes them when feedback or its reader goes. */
    @Column(name = "reader_id")
    private @Nullable UUID readerId;

    @Column(name = "practice_id")
    private @Nullable Long practiceId;

    @Enumerated(EnumType.STRING)
    @Column(length = 6)
    private ReviewStepView.@Nullable Model model;

    @Column(length = 128)
    private @Nullable String phase;

    @Column(length = 255)
    private @Nullable String branch;

    @Enumerated(EnumType.STRING)
    @Column(length = 6)
    private ReviewStepView.@Nullable Effort effort;

    /** The {@code person_evidence_copy} that the job read by then: an output counts only for the same copy. */
    @Column(name = "evidence_copy_id", nullable = false)
    private UUID evidenceCopyId;

    @Column(name = "job_attempt", nullable = false)
    private int jobAttempt;

    @Column(name = "run_id", nullable = false)
    private UUID runId;

    @Column(name = "lease_epoch", nullable = false)
    private int leaseEpoch;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private ReviewStepView.State status;

    @Enumerated(EnumType.STRING)
    @Column(length = 32)
    private ReviewStepView.@Nullable FailureReason reason;

    @Column(name = "asked_at", nullable = false)
    private Instant askedAt;

    @Column(name = "started_at")
    private @Nullable Instant startedAt;

    @Column(name = "ended_at")
    private @Nullable Instant endedAt;

    /** All the words of a call. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private @Nullable JsonNode content;

    @Column(name = "content_bytes", nullable = false)
    private int contentBytes;
}
