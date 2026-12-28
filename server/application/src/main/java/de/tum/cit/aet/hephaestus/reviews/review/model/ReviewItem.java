package de.tum.cit.aet.hephaestus.reviews.review.model;

import de.tum.cit.aet.hephaestus.reviews.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.reviews.spi.RawObservationAccess;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.io.Serializable;
import java.time.Instant;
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
@RawObservationAccess
@Table(
        name = "review_item",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_review_item_workspace",
                    columnNames = {"review_id", "practice_id", "item_id", "workspace_id"})
        })
@IdClass(ReviewItem.Id.class)
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ReviewItem {
    /** History only: several migrated results for one assignment, and none chosen. No code writes it. */
    public static final String LEGACY_AMBIGUOUS_RESULTS = "LEGACY_AMBIGUOUS_RESULTS";

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @jakarta.persistence.Id
    @Column(name = "review_id", nullable = false)
    private UUID reviewId;

    @jakarta.persistence.Id
    @Column(name = "practice_id", nullable = false)
    private long practiceId;

    @jakarta.persistence.Id
    @Column(name = "item_id", nullable = false)
    private long itemId;

    @Column(name = "item_kind", nullable = false, length = 64, updatable = false)
    private String itemKind;

    @Column(name = "item_path", columnDefinition = "TEXT", updatable = false)
    private @Nullable String itemPath;

    @Column(name = "item_version", columnDefinition = "TEXT")
    private @Nullable String itemVersion;

    @Default
    @Enumerated(EnumType.STRING)
    @ColumnDefault("'LISTED'")
    @Setter(AccessLevel.NONE)
    @Column(name = "state", nullable = false, length = 16)
    private ReviewItemState state = ReviewItemState.LISTED;

    @RawObservationAccess
    @Column(name = "result_id")
    private @Nullable UUID resultId;

    @Column(name = "job_id")
    private @Nullable UUID jobId;

    @Column(name = "attempted_at")
    private @Nullable Instant attemptedAt;

    @RawObservationAccess
    @Column(name = "reason", length = 128)
    private @Nullable String reason;

    @RawObservationAccess
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "detail", columnDefinition = "jsonb")
    private @Nullable JsonNode detail;

    @Column(name = "staged_attempt")
    private @Nullable Integer stagedAttempt;

    /**
     * The copy of the work that this membership is checked on, by its receipt; null until a capture found the practice
     * ready. A later attempt that captures the work again changes it only for the practices that it still runs.
     */
    @Column(name = "evidence_copy_id")
    private @Nullable UUID evidenceCopyId;

    /** The attempt holds a candidate result for this membership until admission decides. */
    public void stage() {
        moveTo(ReviewItemState.STAGED);
    }

    /** A lost capture takes its unsealed answer with it. */
    public void restartAfterCopyLoss() {
        if (stagedAttempt == null || (state != ReviewItemState.STAGED && state != ReviewItemState.WITHHELD))
            throw new IllegalStateException("Only a saved and unsealed practice can start again");
        state = ReviewItemState.LISTED;
        stagedAttempt = null;
        attemptedAt = null;
        evidenceCopyId = null;
        reason = null;
        detail = null;
    }

    /** Admission wrote this membership's result. */
    public void judge(UUID resultId) {
        moveTo(ReviewItemState.JUDGED);
        this.resultId = resultId;
    }

    /** Admission kept this trial membership's candidate in the trial's report, and wrote no result. */
    public void tried() {
        moveTo(ReviewItemState.TRIED);
    }

    /** An earlier result of the same frozen item and practice answers this membership. */
    public void reuse(UUID resultId) {
        moveTo(ReviewItemState.REUSED);
        this.resultId = resultId;
    }

    /**
     * Whether this membership's run produced a candidate: admission kept it as a result or in a trial's report, an
     * earlier result answers it, or admission or staging refused it. A membership that ended for any other reason, or
     * that is still listed or staged, produced none.
     */
    public boolean producedCandidate() {
        return switch (state) {
            case JUDGED, TRIED, REUSED -> true;
            case WITHHELD -> CandidateRefusal.isWireValue(reason);
            case LISTED, STAGED -> false;
        };
    }

    /** Whether selection already left this practice out, so that the review never took it up. */
    public boolean leftOutAtSelection() {
        return state == ReviewItemState.WITHHELD && jobId == null && attemptedAt == null;
    }

    /** Ends this membership without a result, for a recorded reason. */
    public void withhold(String reason) {
        moveTo(ReviewItemState.WITHHELD);
        this.reason = reason;
    }

    /** Ends this membership without a result, for a recorded reason that the message explains. */
    public void withhold(String reason, String message, Instant at) {
        withhold(reason);
        var kept = detail instanceof ObjectNode node ? node.deepCopy() : JsonNodeFactory.instance.objectNode();
        kept.put("withholdingMessage", message);
        detail = kept;
        attemptedAt = at;
    }

    private void moveTo(ReviewItemState next) {
        if (!state.canTransitionTo(next)) {
            throw new IllegalStateException("A review item cannot move from " + state + " to " + next);
        }
        state = next;
    }

    public record Id(UUID reviewId, long practiceId, long itemId) implements Serializable {}
}
