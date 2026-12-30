package de.tum.cit.aet.hephaestus.reviews.review.model;

import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackWriting;
import de.tum.cit.aet.hephaestus.reviews.spi.RawObservationAccess;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCause;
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
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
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
        indexes = @Index(name = "idx_review_runtime_manifest", columnList = "workspace_id,runtime_manifest_id"),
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

    /** What asked for the review, when it is not the event, the batch or the person above: see {@link #cause()}. */
    @Enumerated(EnumType.STRING)
    @Column(name = "cause_source", length = 16, updatable = false)
    private ReviewCause.@Nullable Source causeSource;

    /** The id of that cause. It never names a person. */
    @Column(name = "cause_id", length = 512, updatable = false)
    private @Nullable String causeId;

    /** The id of the first cause of the chain. Null when the cause of this review is the first. */
    @Column(name = "cause_root", length = 512, updatable = false)
    private @Nullable String causeRoot;

    /** What the review is asked to look at again, in the asker's words. The erasure of the asker clears it. */
    @RawObservationAccess
    @Column(name = "question", columnDefinition = "TEXT", updatable = false)
    private @Nullable String question;

    /** The pinned sources that the question is about: a list of {@code ReviewQuestion.Source}. */
    @RawObservationAccess
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "question_sources", columnDefinition = "jsonb", updatable = false)
    private @Nullable JsonNode questionSources;

    @Default
    @Enumerated(EnumType.STRING)
    @ColumnDefault("'QUEUED'")
    @Column(name = "status", nullable = false, length = 16)
    @Setter(AccessLevel.NONE)
    private ReviewStatus status = ReviewStatus.QUEUED;

    /** The digest of the engine build that started the review. */
    @Column(name = "engine_build", length = 64)
    private @Nullable String engineBuild;

    /** The board writer's pin or a value from a release that chose between feedback writers. */
    @Column(name = "feedback_producer", length = 16, insertable = false, updatable = false)
    @Setter(AccessLevel.NONE)
    private @Nullable String feedbackProducer;

    @Enumerated(EnumType.STRING)
    @Column(name = "stop_reason", length = 48)
    @Setter(AccessLevel.NONE)
    @RawObservationAccess
    private @Nullable ReviewStopReason stopReason;

    @Enumerated(EnumType.STRING)
    @Column(name = "feedback_writing", length = 16)
    private @Nullable FeedbackWriting feedbackWriting;

    @Column(name = "work_feedback_at")
    private @Nullable Instant workFeedbackAt;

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
     * The review's first seal: when its first result was recorded (ADR 0167 decision 2). It stays when retention or an
     * erasure deletes that result. Only the admission of a result sets it, once, and the database refuses a change.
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
    @Column(name = "runtime_pin", columnDefinition = "jsonb")
    private @Nullable JsonNode runtimePin;

    @Column(name = "runtime_manifest_id")
    private @Nullable UUID runtimeManifestId;

    @Column(name = "request_key")
    private @Nullable UUID requestKey;

    @Column(name = "request_digest", length = 64)
    private @Nullable String requestDigest;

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
     * Whether this is a trial that someone other than {@code accountId} started.
     */
    public boolean isTrialOfAnother(long accountId) {
        return origin == ReviewOrigin.TRIAL && (requestedById == null || requestedById != accountId);
    }

    /**
     * What started the review. An event and a batch have a link of their own. The cause of a person's request is the
     * request, so this review names it, and nothing here names the person. A review of an earlier release can have lost
     * its link: then it names itself too.
     */
    public ReviewCause cause() {
        if (causeSource != null && causeId != null) return new ReviewCause(causeSource, causeId, causeRoot);
        return switch (origin) {
            case EVENT -> cause(ReviewCause.Source.EVENT, eventId);
            case SCHEDULE, BACKFILL -> cause(ReviewCause.Source.SCHEDULE, batchId);
            case REQUEST, TRIAL -> cause(ReviewCause.Source.PERSON, null);
        };
    }

    private ReviewCause cause(ReviewCause.Source source, @Nullable UUID link) {
        return new ReviewCause(source, (link == null ? id : link).toString(), causeRoot);
    }

    /** Only the native comment id identifies a command for delivery. Earlier reviews have no such id. */
    public Optional<ReviewRequest.CommentAnswer> command() {
        return ReviewCommand.parse(kind, origin, checks.path(COMMENT_ANSWER));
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

    /** Records the first cancellation request while an invocation may still have to settle. */
    public boolean requestCancel() {
        if (status.isTerminal() || cancelRequested) return false;
        cancelRequested = true;
        return true;
    }

    /** Stops an invocation that remains open after the review ended. The review keeps its status. */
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
