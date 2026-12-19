package de.tum.cit.aet.hephaestus.reviews.practices.review.model;

import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.FeedbackProducer;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.RawObservationAccess;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.ReviewAudience;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Builder.Default;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

@Entity
@Table(
        name = "review",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_review_request",
                    columnNames = {"workspace_id", "request_key"}),
            @UniqueConstraint(
                    name = "uk_review_workspace",
                    columnNames = {"id", "workspace_id"})
        })
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@RawObservationAccess
public class Review {
    public static final String COMMENT_ANSWER = "commentAnswer";

    @Id
    @Column(name = "id", nullable = false)
    private UUID id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Column(name = "item_id", nullable = false)
    private long itemId;

    @Default
    @Enumerated(EnumType.STRING)
    @ColumnDefault("'ITEM'")
    @Column(name = "kind", nullable = false, length = 8)
    private ReviewKind kind = ReviewKind.ITEM;

    @Column(name = "item_version", columnDefinition = "TEXT")
    private @Nullable String itemVersion;

    @Column(name = "base_version", columnDefinition = "TEXT")
    private @Nullable String baseVersion;

    @Enumerated(EnumType.STRING)
    @Column(name = "origin", nullable = false, length = 16)
    private ReviewOrigin origin;

    @Column(name = "event_id")
    private @Nullable UUID eventId;

    @Column(name = "batch_id")
    private @Nullable UUID batchId;

    @Column(name = "requested_by_id")
    private @Nullable Long requestedById;

    @Default
    @Enumerated(EnumType.STRING)
    @ColumnDefault("'QUEUED'")
    @Column(name = "status", nullable = false, length = 16)
    @Setter(AccessLevel.NONE)
    private ReviewStatus status = ReviewStatus.QUEUED;

    /**
     * The producer of the review's outcomes, which its first seal pins (ADR 0160). A new review starts without one. A
     * review that a server before the pin wrote takes the column default, LEGACY. Only the pin writes it.
     */
    @Enumerated(EnumType.STRING)
    @ColumnDefault("'LEGACY'")
    @Column(name = "feedback_producer", length = 16, updatable = false)
    @Setter(AccessLevel.NONE)
    private @Nullable FeedbackProducer feedbackProducer;

    @Enumerated(EnumType.STRING)
    @Column(name = "stop_reason", length = 48)
    @Setter(AccessLevel.NONE)
    @RawObservationAccess
    private @Nullable ReviewStopReason stopReason;

    @Column(name = "budget_usd", precision = 18, scale = 6)
    private @Nullable BigDecimal budgetUsd;

    @Default
    @ColumnDefault("0")
    @Column(name = "rollout_revision", nullable = false)
    private long rolloutRevision = 0L;

    @Column(name = "ordered_at", nullable = false)
    private Instant orderedAt;

    @ColumnDefault("now()")
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "admitted_at")
    private @Nullable Instant admittedAt;

    @Column(name = "completed_at")
    @Setter(AccessLevel.NONE)
    private @Nullable Instant completedAt;

    /**
     * The review's first seal: when its first result was recorded (ADR 0167 decision 2). Team guidance reads it for its
     * earliest seal. Only the result writer sets it, once, and the database refuses any later change.
     */
    @Column(name = "sealed_at", insertable = false, updatable = false)
    @Setter(AccessLevel.NONE)
    private @Nullable Instant sealedAt;

    @Column(name = "public_review_at")
    private @Nullable Instant publicReviewAt;

    @RawObservationAccess
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "report", columnDefinition = "jsonb")
    private @Nullable JsonNode report;

    @RawObservationAccess
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "inventory_receipt", columnDefinition = "jsonb")
    private @Nullable JsonNode inventoryReceipt;

    @Column(name = "request_key")
    private @Nullable UUID requestKey;

    @Column(name = "request_digest", length = 64)
    private @Nullable String requestDigest;

    /**
     * The review setup that started this review (ADR 0167 decision 2). Null for a review that no setup started. A
     * deleted setup leaves the review and its own copy of the setup.
     *
     * <p>This field and the three after it are written only with the row: an update never writes them, so a save of a
     * loaded review neither writes back the setup that its key cleared nor asks the database to admit its team again.
     */
    @Column(name = "setup_id", columnDefinition = "UUID", updatable = false)
    private @Nullable UUID setupId;

    /**
     * The lineage of the review's results: the setup that started it, kept after the setup is deleted. Null for the
     * no-setup lineage. Written once, at creation, and never changed.
     */
    @Column(name = "lineage_setup_id", columnDefinition = "UUID", updatable = false)
    private @Nullable UUID lineageSetupId;

    /** What the review pinned, set once at creation. The database requires it ({@code ck_review_audience_required}). */
    @Enumerated(EnumType.STRING)
    @Column(name = "version_kind", length = 24, updatable = false)
    private ReviewVersionKind versionKind;

    /** Who reads the review, set once at creation (ADR 0167 decision 3). The database requires it. */
    @Enumerated(EnumType.STRING)
    @Column(name = "audience", length = 16, updatable = false)
    private ReviewAudience audience;

    /** The team project of a {@code TEAM} audience, and of no other. */
    @Column(name = "audience_team_id", columnDefinition = "UUID", updatable = false)
    private @Nullable UUID audienceTeamId;

    /** Someone asked to cancel the review; it ends CANCELLED once no invocation of it runs. */
    @Default
    @ColumnDefault("false")
    @Column(name = "cancel_requested", nullable = false)
    @Setter(AccessLevel.NONE)
    private boolean cancelRequested = false;

    @Default
    @JdbcTypeCode(SqlTypes.JSON)
    @ColumnDefault("'{}'")
    @Column(name = "checks", nullable = false, columnDefinition = "jsonb")
    private JsonNode checks = JsonNodeFactory.instance.objectNode();

    /**
     * Whether this is a trial that someone other than {@code accountId} started. A trial can quote the work it read, and
     * only the admin who started it learns that it exists: to anyone else it reads as unknown (ADR 0118).
     */
    public boolean isTrialOfAnother(long accountId) {
        return origin == ReviewOrigin.TRIAL && (requestedById == null || requestedById != accountId);
    }

    /** Only the native comment id identifies a command for delivery. Earlier reviews have no such id. */
    public Optional<ReviewRequest.CommentAnswer> command() {
        var stored = checks.path(COMMENT_ANSWER);
        var id = stored.path("commentId");
        if (id.isMissingNode()) return Optional.empty();
        if (kind != ReviewKind.ITEM
                || origin != ReviewOrigin.REQUEST
                || !id.isIntegralNumber()
                || !id.canConvertToLong()
                || id.longValue() <= 0) throw new IllegalArgumentException("Invalid review command");
        return Optional.of(new ReviewRequest.CommentAnswer(
                IntegrationKind.valueOf(stored.path("kind").asString("")),
                id.longValue(),
                stored.path("address").isString() ? stored.path("address").asString() : null));
    }

    /** Whether the scan's inventory listed every file of its commit. */
    public boolean inventoryComplete() {
        var receipt = inventoryReceipt;
        return receipt != null && receipt.path("complete").asBoolean();
    }

    /** Starts an admitted review, preserving the first start when a later invocation resumes it. */
    public boolean start(Instant now) {
        if (cancelRequested || !status.canTransitionTo(ReviewStatus.RUNNING)) return false;
        if (status == ReviewStatus.QUEUED) {
            status = ReviewStatus.RUNNING;
            if (!checks.has("startedAt")) {
                var started = (ObjectNode) checks.deepCopy();
                started.put("startedAt", now.toString());
                checks = started;
            }
        }
        return true;
    }

    /** Queues an active review again; a terminal review stays final. */
    public boolean requeue() {
        if (!status.canTransitionTo(ReviewStatus.QUEUED)) return false;
        status = ReviewStatus.QUEUED;
        return true;
    }

    /** Records the first cancellation request while an invocation may still have to settle. */
    public boolean requestCancel() {
        if (status.isTerminal() || cancelRequested) return false;
        cancelRequested = true;
        return true;
    }

    /** Ends once, with the reason and time implied by the final state. */
    public void end(ReviewStatus next, @Nullable ReviewStopReason reason, Instant at) {
        if (!next.isTerminal()) throw new IllegalArgumentException("A review must end in a terminal status.");
        if (!status.canTransitionTo(next)) throw new IllegalStateException("A terminal review cannot end again.");
        if (cancelRequested && next != ReviewStatus.CANCELLED)
            throw new IllegalStateException("A requested cancellation must end cancelled.");
        if ((next == ReviewStatus.COMPLETE) != (reason == null))
            throw new IllegalArgumentException("Only a complete review ends without a stop reason.");
        status = next;
        stopReason = reason;
        completedAt = at;
    }
}
