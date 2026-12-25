package de.tum.cit.aet.hephaestus.mentor.composition;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.jspecify.annotations.Nullable;

/**
 * A review keeps its first public acceptance time. Each job has a separate row for its digest and private preparation
 * times so that retention and erasure remove them with the job.
 */
@Entity
@Table(
        name = "composition_record",
        indexes = {
            @Index(name = "idx_composition_record_review", columnList = "review_id, workspace_id"),
            @Index(name = "uk_composition_record_job", columnList = "job_id, workspace_id", unique = true)
        })
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CompositionRecord {

    @Id
    @Column(name = "id", nullable = false, columnDefinition = "UUID")
    private UUID id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Column(name = "review_id", nullable = false, columnDefinition = "UUID")
    private UUID reviewId;

    @Column(name = "job_id", columnDefinition = "UUID")
    private @Nullable UUID jobId;

    @Column(name = "public_review_at")
    private @Nullable Instant publicReviewAt;

    @Setter
    @Column(name = "public_review_digest", length = 64)
    private @Nullable String publicReviewDigest;

    @Setter
    @Column(name = "practice_page_prepared_at")
    private @Nullable Instant practicePagePreparedAt;

    @Setter
    @Column(name = "conversation_prepared_at")
    private @Nullable Instant conversationPreparedAt;

    public static CompositionRecord forJob(long workspaceId, UUID reviewId, UUID jobId) {
        var record = new CompositionRecord(workspaceId, reviewId);
        record.jobId = jobId;
        return record;
    }

    public static CompositionRecord accepted(long workspaceId, UUID reviewId, Instant acceptedAt) {
        var record = new CompositionRecord(workspaceId, reviewId);
        record.publicReviewAt = acceptedAt;
        return record;
    }

    private CompositionRecord(long workspaceId, UUID reviewId) {
        this.id = UUID.randomUUID();
        this.workspaceId = workspaceId;
        this.reviewId = reviewId;
    }
}
