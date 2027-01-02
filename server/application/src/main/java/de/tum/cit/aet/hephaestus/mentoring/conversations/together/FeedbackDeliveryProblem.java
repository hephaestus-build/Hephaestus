package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * What the plan last learned about one point of the item: a Finding, which Reviews owns. This row is the state on which
 * the plan's entries were last decided, so a step on the plan needs no read outside the item's lock.
 */
@Entity
@Table(name = "feedback_delivery_problem")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class FeedbackDeliveryProblem {
    @Embeddable
    record Id(
            @Column(name = "item_id", nullable = false) long itemId,

            @Column(name = "problem_id", nullable = false, columnDefinition = "UUID")
            UUID problemId)
            implements Serializable {}

    @EmbeddedId
    private Id id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false, length = 16)
    private Problem.State state;

    @Column(name = "version", nullable = false)
    private int version;

    @Column(name = "revision", nullable = false, columnDefinition = "TEXT")
    private String revision;

    /**
     * The newest version of the Finding, which has its words. The plan stores none of them: a statement can name
     * somebody, and an erasure looks for that in the Finding ({@link PlannedProblems}).
     */
    @Column(name = "finding_version_id", nullable = false)
    private UUID findingVersionId;

    /** The newest review that said it. */
    @Column(name = "review_id", nullable = false)
    private UUID reviewId;

    @Column(name = "said_at", nullable = false)
    private Instant saidAt;

    /** CRITICAL, MAJOR or MINOR. Null for something that the person did well. */
    @Column(name = "severity", length = 8)
    private @Nullable String severity;

    FeedbackDeliveryProblem(
            long workspaceId, long itemId, UUID reviewId, Instant at, String revision, ItemPlans.Update update) {
        this.id = new Id(itemId, update.finding());
        this.workspaceId = workspaceId;
        this.state = Problem.State.OPEN;
        this.version = 1;
        this.revision = revision;
        this.reviewId = reviewId;
        this.saidAt = at;
        reworded(update);
    }

    final void said(UUID review, Instant at, String atRevision, ItemPlans.Update update) {
        reviewId = review;
        saidAt = at;
        revision = atRevision;
        reworded(update);
    }

    /** A decision about a dispute gives other words, and no review said them. */
    final void reworded(ItemPlans.Update update) {
        findingVersionId = update.version();
        severity = update.severity();
    }

    boolean isSerious() {
        return serious(severity);
    }

    static boolean serious(@Nullable String severity) {
        return severity != null && !"MINOR".equals(severity);
    }

    boolean isStrength() {
        return severity == null;
    }

    UUID problemId() {
        return id.problemId();
    }

    void changed(Problem.State next) {
        state = next;
        version += 1;
    }
}
