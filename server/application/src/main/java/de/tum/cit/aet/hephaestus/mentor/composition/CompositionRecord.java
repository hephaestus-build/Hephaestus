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
 * What the Mentor's composition of one review job recorded: when the public composition was accepted, the digest of the
 * accepted package, and when the private pieces were prepared. the composition service writes them in the transaction
 * that writes the feedback they describe.
 *
 * <p>The acceptance time belongs to the review: one review has at most one row that holds it. It outlives the job, which
 * retention deletes, so a deleted job leaves its row with no job.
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

    @Setter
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

    public static CompositionRecord of(long workspaceId, UUID reviewId, UUID jobId) {
        var record = new CompositionRecord();
        record.id = UUID.randomUUID();
        record.workspaceId = workspaceId;
        record.reviewId = reviewId;
        record.jobId = jobId;
        return record;
    }
}
