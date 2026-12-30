package de.tum.cit.aet.hephaestus.reviews.runtime;

import de.tum.cit.aet.hephaestus.reviews.spi.RawObservationAccess;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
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

@Entity
@Table(
        name = "review_target",
        indexes = {
            @Index(name = "idx_review_target_person", columnList = "person_account_id,workspace_id,review_id"),
            @Index(name = "idx_review_target_run", columnList = "workspace_id,review_id,run_id"),
            @Index(name = "idx_review_target_version", columnList = "practice_version_id,workspace_id")
        },
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uk_review_target_subject",
                        columnNames = {
                            "workspace_id",
                            "review_id",
                            "practice_version_id",
                            "item_id",
                            "person_account_id",
                            "role",
                            "thread"
                        }))
@Getter
@NoArgsConstructor
@RawObservationAccess
class ReviewTarget {
    @Id
    private UUID id;

    @Column(name = "workspace_id")
    private long workspaceId;

    @Column(name = "review_id")
    private UUID reviewId;

    @Column(name = "run_id")
    private UUID runId;

    @Column(name = "practice_version_id")
    private long practiceVersionId;

    private long practiceId;

    @Column(name = "item_id")
    private long itemId;

    @Column(name = "person_account_id")
    private @Nullable Long person;

    @Column(length = 32)
    private @Nullable String role;

    @Column(columnDefinition = "text")
    private @Nullable String thread;

    private @Nullable UUID resultId;
    private @Nullable String closureDigest;
    private @Nullable Instant closedAt;
    private @Nullable String reason;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private @Nullable JsonNode closure;

    ReviewTarget(ReviewRun run, long practice, long version, long item, @Nullable Long account, @Nullable String role) {
        this.id = UUID.randomUUID();
        this.workspaceId = run.getWorkspaceId();
        this.reviewId = run.getReviewId();
        this.runId = run.getRunId();
        this.practiceId = practice;
        this.practiceVersionId = version;
        this.itemId = item;
        if ((account == null) != (role == null)) throw new IllegalArgumentException("Only a person has a role");
        this.person = account;
        this.role = role;
    }

    boolean replay(String digest) {
        if (closedAt == null) return false;
        RuntimeProtocol.require(digest.equals(closureDigest), "conflict");
        return true;
    }

    void close(String digest, JsonNode outcome, @Nullable UUID result, @Nullable String gap, Instant now) {
        if (replay(digest)) return;
        closureDigest = digest;
        resultId = result;
        reason = gap;
        closedAt = now;
        closure = outcome;
    }
}
