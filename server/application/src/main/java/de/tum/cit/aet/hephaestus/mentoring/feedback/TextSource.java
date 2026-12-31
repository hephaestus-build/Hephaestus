package de.tum.cit.aet.hephaestus.mentoring.feedback;

import de.tum.cit.aet.hephaestus.mentoring.basis.SourceKind;
import de.tum.cit.aet.hephaestus.mentoring.basis.SourceRoute;
import de.tum.cit.aet.hephaestus.reviews.spi.RawObservationAccess;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.util.Objects;
import java.util.UUID;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.Immutable;
import org.jspecify.annotations.Nullable;

/**
 * Exactly one column owns a row. A citation has {@code feedback_id} and names a result and optionally a problem.
 * Other sources that the call read for a card have {@code composed_id}. An answer's reads have {@code basis_id}.
 * Only citations have {@code result_id}, even when a call or an answer read a result. The database derives
 * the common source id from the typed keys. An answer keeps its external references after the source is deleted
 * so erasure can find the answer.
 */
@Entity
@RawObservationAccess
@Immutable
@Table(
        name = "text_source",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_text_source_workspace_id",
                    columnNames = {"id", "workspace_id"}),
            @UniqueConstraint(
                    name = "uk_text_source_entry",
                    columnNames = {"basis_id", "entry_id"}),
            @UniqueConstraint(
                    name = "uk_text_source_read",
                    columnNames = {"basis_id", "file", "read_id", "source_kind", "via"})
        },
        indexes = {
            @Index(name = "idx_text_source_composed", columnList = "composed_id, workspace_id"),
            @Index(name = "idx_text_source_result", columnList = "result_id, workspace_id"),
            @Index(name = "idx_text_source_order", columnList = "feedback_id, ordinal, id"),
            @Index(name = "idx_text_source_entry", columnList = "entry_id, workspace_id"),
            @Index(name = "idx_text_source_source", columnList = "workspace_id, source_kind, source_id"),
            @Index(name = "idx_text_source_turn", columnList = "turn_id, workspace_id")
        })
@Getter
@NoArgsConstructor
public class TextSource {
    @Id
    @RawObservationAccess.Metadata
    @Column(name = "id", nullable = false)
    private UUID id;

    @RawObservationAccess.Metadata
    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @RawObservationAccess.Metadata
    @Enumerated(EnumType.STRING)
    @ColumnDefault("'RESULT'")
    @Column(name = "source_kind", length = 32, nullable = false)
    private SourceKind sourceKind;

    @RawObservationAccess.Metadata
    @Column(name = "source_id", length = 64, nullable = false, insertable = false, updatable = false)
    private String sourceId;

    @RawObservationAccess.Metadata
    @Column(name = "source_revision", columnDefinition = "TEXT")
    private @Nullable String sourceRevision;

    @RawObservationAccess.Metadata
    @Column(name = "basis_id")
    private @Nullable UUID basisId;

    @RawObservationAccess.Metadata
    @Column(name = "entry_id")
    private @Nullable UUID entryId;

    @RawObservationAccess.Metadata
    @Column(name = "turn_id")
    private @Nullable UUID turnId;

    @RawObservationAccess.Metadata
    @Column(name = "read_id", length = 64)
    private @Nullable String readId;

    @RawObservationAccess.Metadata
    @Enumerated(EnumType.STRING)
    @Column(name = "via", length = 16)
    private @Nullable SourceRoute via;

    @RawObservationAccess.Metadata
    @Column(name = "file", length = 128)
    private @Nullable String file;

    @RawObservationAccess.Metadata
    @Column(name = "composed_id")
    private @Nullable UUID composedId;

    @RawObservationAccess.Metadata
    @Column(name = "feedback_id")
    private @Nullable UUID feedbackId;

    @RawObservationAccess.Metadata
    @Column(name = "result_id")
    private @Nullable UUID resultId;

    @RawObservationAccess.Metadata
    @Column(name = "problem_id")
    private @Nullable UUID problemId;

    /**
     * The trigger {@code text_source_one_audience} copies this and the two values below from the result of a citation
     * and its review. The SQL of the staff list reads them. An instance that this transaction built does not have them.
     */
    @RawObservationAccess.Metadata
    @Column(name = "practice_id", insertable = false, updatable = false)
    private @Nullable Long practiceId;

    @RawObservationAccess.Metadata
    @Column(name = "review_id", insertable = false, updatable = false)
    private @Nullable UUID reviewId;

    @RawObservationAccess.Metadata
    @Enumerated(EnumType.STRING)
    @Column(name = "review_audience", length = 16, insertable = false, updatable = false)
    private @Nullable ReviewAudience reviewAudience;

    @Column(name = "person_account_id")
    private @Nullable Long developerId;

    @RawObservationAccess.Metadata
    @Column(name = "ordinal")
    private @Nullable Integer ordinal;

    /** Only feedback uses the entity to write. A conversation binds its sources in bulk. */
    @Builder
    private TextSource(
            UUID id,
            long workspaceId,
            UUID feedbackId,
            UUID resultId,
            @Nullable UUID problemId,
            long developerId,
            int ordinal) {
        this.id = id;
        this.workspaceId = workspaceId;
        this.sourceKind = SourceKind.RESULT;
        this.sourceId = resultId.toString();
        this.feedbackId = feedbackId;
        this.resultId = resultId;
        this.problemId = problemId;
        this.developerId = developerId;
        this.ordinal = ordinal;
    }

    public UUID getFeedbackId() {
        return Objects.requireNonNull(feedbackId);
    }

    public UUID getResultId() {
        return Objects.requireNonNull(resultId);
    }

    public int getOrdinal() {
        return Objects.requireNonNull(ordinal);
    }
}
