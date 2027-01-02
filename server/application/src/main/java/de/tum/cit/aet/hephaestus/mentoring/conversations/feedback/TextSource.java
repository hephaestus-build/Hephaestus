package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.mentoring.conversations.basis.SourceKind;
import de.tum.cit.aet.hephaestus.mentoring.conversations.basis.SourceRoute;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.reviews.review.spi.RawCheckAccess;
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
 * Exactly one column owns a row. A citation has {@code feedback_id} and names a check and optionally a problem.
 * Other sources that the call read for a card have {@code composed_id}. An answer's reads have {@code basis_id}.
 * Only citations have {@code check_id}, even when a call or an answer read a check. The database derives
 * the common source id from the typed keys. An answer keeps its external references after the source is deleted
 * so erasure can find the answer.
 */
@Entity
@RawCheckAccess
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
            @Index(name = "idx_text_source_result", columnList = "check_id, workspace_id"),
            @Index(name = "idx_text_source_order", columnList = "feedback_id, ordinal, id"),
            @Index(name = "idx_text_source_entry", columnList = "entry_id, workspace_id"),
            @Index(name = "idx_text_source_source", columnList = "workspace_id, source_kind, source_id"),
            @Index(name = "idx_text_source_turn", columnList = "turn_id, workspace_id")
        })
@Getter
@NoArgsConstructor
public class TextSource {
    @Id
    @RawCheckAccess.Metadata
    @Column(name = "id", nullable = false)
    private UUID id;

    @RawCheckAccess.Metadata
    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @RawCheckAccess.Metadata
    @Enumerated(EnumType.STRING)
    @ColumnDefault("'CHECK'")
    @Column(name = "source_kind", length = 32, nullable = false)
    private SourceKind sourceKind;

    @RawCheckAccess.Metadata
    @Column(name = "source_id", length = 64, nullable = false, insertable = false, updatable = false)
    private String sourceId;

    @RawCheckAccess.Metadata
    @Column(name = "source_revision", columnDefinition = "TEXT")
    private @Nullable String sourceRevision;

    @RawCheckAccess.Metadata
    @Column(name = "basis_id")
    private @Nullable UUID basisId;

    @RawCheckAccess.Metadata
    @Column(name = "entry_id")
    private @Nullable UUID entryId;

    @RawCheckAccess.Metadata
    @Column(name = "turn_id")
    private @Nullable UUID turnId;

    @RawCheckAccess.Metadata
    @Column(name = "read_id", length = 64)
    private @Nullable String readId;

    @RawCheckAccess.Metadata
    @Enumerated(EnumType.STRING)
    @Column(name = "via", length = 16)
    private @Nullable SourceRoute via;

    @RawCheckAccess.Metadata
    @Column(name = "file", length = 128)
    private @Nullable String file;

    @RawCheckAccess.Metadata
    @Column(name = "composed_id")
    private @Nullable UUID composedId;

    @RawCheckAccess.Metadata
    @Column(name = "feedback_id")
    private @Nullable UUID feedbackId;

    @RawCheckAccess.Metadata
    @Column(name = "check_id")
    private @Nullable UUID checkId;

    @RawCheckAccess.Metadata
    @Column(name = "problem_id")
    private @Nullable UUID problemId;

    /**
     * The trigger {@code text_source_one_audience} copies this and the two values below from the check of a citation
     * and its review. The SQL of the staff list reads them. An instance that this transaction built does not have them.
     */
    @RawCheckAccess.Metadata
    @Column(name = "practice_id", insertable = false, updatable = false)
    private @Nullable Long practiceId;

    @RawCheckAccess.Metadata
    @Column(name = "review_id", insertable = false, updatable = false)
    private @Nullable UUID reviewId;

    @RawCheckAccess.Metadata
    @Enumerated(EnumType.STRING)
    @Column(name = "review_audience", length = 16, insertable = false, updatable = false)
    private @Nullable ReviewAudience reviewAudience;

    @Column(name = "person_account_id")
    private @Nullable Long developerId;

    @RawCheckAccess.Metadata
    @Column(name = "ordinal")
    private @Nullable Integer ordinal;

    /** Only feedback uses the entity to write. A conversation binds its sources in bulk. */
    @Builder
    private TextSource(
            UUID id,
            long workspaceId,
            UUID feedbackId,
            UUID checkId,
            @Nullable UUID problemId,
            long developerId,
            int ordinal) {
        this.id = id;
        this.workspaceId = workspaceId;
        this.sourceKind = SourceKind.CHECK;
        this.sourceId = checkId.toString();
        this.feedbackId = feedbackId;
        this.checkId = checkId;
        this.problemId = problemId;
        this.developerId = developerId;
        this.ordinal = ordinal;
    }

    public UUID getFeedbackId() {
        return Objects.requireNonNull(feedbackId);
    }

    public UUID getCheckId() {
        return Objects.requireNonNull(checkId);
    }

    public int getOrdinal() {
        return Objects.requireNonNull(ordinal);
    }
}
