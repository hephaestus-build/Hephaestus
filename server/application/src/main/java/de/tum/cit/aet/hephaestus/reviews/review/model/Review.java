package de.tum.cit.aet.hephaestus.reviews.review.model;

import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackProducer;
import de.tum.cit.aet.hephaestus.reviews.spi.RawObservationAccess;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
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
    /** This marker survives case deletion. A retry may never fall back to a live capture. */
    public boolean isSavedTrial() {
        return kind == ReviewKind.TRIAL && checks.path("savedTrial").asBoolean(false);
    }

    public static final String COMMENT_ANSWER = "commentAnswer";

    /** The runs of workflow packages in a review, or absent if none of its practices names a package. */
    public static final String INVOCATIONS = "invocations";

    @RawObservationAccess.Metadata
    @Id
    @Column(name = "id", nullable = false)
    private UUID id;

    @RawObservationAccess.Metadata
    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Column(name = "item_id", nullable = false)
    private long itemId;

    @Column(name = "item_kind", nullable = false, length = 64, updatable = false)
    private String itemKind;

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

    @Column(name = "saved_case_id", updatable = false)
    private @Nullable UUID savedCaseId;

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

    /** The digest of the engine build that started the review. */
    @Column(name = "engine_build", length = 64)
    private @Nullable String engineBuild;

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
     * The review's first seal: when its first result was recorded (ADR 0167 decision 2). Only the result
     * writer sets it, once, and the database refuses any later change.
     */
    @Column(name = "sealed_at", insertable = false, updatable = false)
    @Setter(AccessLevel.NONE)
    private @Nullable Instant sealedAt;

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
    @RawObservationAccess.Metadata
    @Enumerated(EnumType.STRING)
    @Column(name = "version_kind", length = 24, updatable = false)
    private ReviewVersionKind versionKind;

    /** Who reads the review, set once at creation (ADR 0167 decision 3). The database requires it. */
    @RawObservationAccess.Metadata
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
     * Whether this is a trial that someone other than {@code accountId} started. A trial can quote the work it read, so
     * to anyone else it reads as unknown. The other admins see only the trial state of its practice (ADR 0118).
     */
    public boolean isTrialOfAnother(long accountId) {
        return origin == ReviewOrigin.TRIAL && (requestedById == null || requestedById != accountId);
    }

    /** A saved trial belongs on the comparison and trial routes, which check the current case access. */
    public boolean hiddenFromReviewHistory(long accountId) {
        return isSavedTrial() || isTrialOfAnother(accountId);
    }

    /** Only the native comment id identifies a command for delivery. Earlier reviews have no such id. */
    public Optional<ReviewRequest.CommentAnswer> command() {
        return ReviewCommand.parse(kind, origin, checks.path(COMMENT_ANSWER));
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

    /** When the review first started; null before that. */
    public @Nullable Instant firstStartedAt() {
        var started = checks.path("startedAt");
        return started.isMissingNode() ? null : Instant.parse(started.asString());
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

    /** Stops the resumed composition of a review that has ended. The review keeps its status. */
    public boolean stopResumed() {
        if (!status.isTerminal() || cancelRequested) return false;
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
