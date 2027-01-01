package de.tum.cit.aet.hephaestus.reviews.model;

import de.tum.cit.aet.hephaestus.reviews.spi.About;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.RawCheckAccess;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Builder.Default;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import tools.jackson.databind.JsonNode;

/**
 * What one target of one run concluded about one revision of an item. It never changes and has no end. Whether it
 * still holds, and whether the work changed since, is computed when somebody reads it. Its quotes are
 * {@link Evidence} rows and its problems are {@link Finding} rows.
 */
@Entity
@Immutable
@Table(
        name = "review_check",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_check_workspace",
                    columnNames = {"id", "workspace_id"}),
            @UniqueConstraint(
                    name = "uk_check_assignment",
                    columnNames = {"id", "practice_id", "item_id", "workspace_id"}),
            @UniqueConstraint(
                    name = "uk_check_about",
                    columnNames = {"id", "about_account_id", "workspace_id"}),
            @UniqueConstraint(
                    name = "uk_check_target",
                    columnNames = {"workspace_id", "target_id"})
        },
        indexes = {
            @Index(
                    name = "idx_check_now",
                    columnList =
                            "workspace_id,item_id,practice_id,about_account_id,about_role,workflow_key,recorded_at DESC,id"),
            @Index(name = "idx_check_about", columnList = "workspace_id,about_account_id,recorded_at DESC,id DESC"),
            @Index(name = "idx_result_admin", columnList = "workspace_id,practice_id,outcome,recorded_at DESC,id"),
            @Index(name = "idx_result_review", columnList = "workspace_id,review_id,practice_id,item_id")
        })
@Getter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@RawCheckAccess
@NamedInterface(name = "model", propagate = false)
public class ReviewCheck {

    @Id
    @RawCheckAccess
    @Column(name = "id", nullable = false)
    private UUID id;

    @Column(name = "workspace_id", nullable = false, updatable = false)
    private long workspaceId;

    /** The target that closed with this check. Null on a check that a release before the runs recorded. */
    @Column(name = "target_id", updatable = false)
    private @Nullable UUID targetId;

    @Column(name = "review_id", nullable = false, updatable = false)
    private UUID reviewId;

    @Column(name = "practice_id", nullable = false, updatable = false)
    private long practiceId;

    @Column(name = "practice_version_id", updatable = false)
    private @Nullable Long practiceVersionId;

    /**
     * The workflow that judged, by its key. Several workflows can check one practice, and each has its own newest
     * check. Null on a check that a release before the runs recorded.
     */
    @Column(name = "workflow_key", length = 64, updatable = false)
    private @Nullable String workflowKey;

    /** The version of {@link #workflowKey} that judged. Null exactly when the key is. */
    @Column(name = "workflow_version_id", updatable = false)
    private @Nullable Long workflowVersionId;

    @Column(name = "item_id", nullable = false, updatable = false)
    private long itemId;

    @Column(name = "item_kind", nullable = false, length = 64, updatable = false)
    private String itemKind;

    /** The revision of the item that the check judged, in the tool's words. */
    @Column(name = "revision", columnDefinition = "TEXT", updatable = false)
    private @Nullable String revision;

    /**
     * The Hephaestus account whose contribution was judged, in the role {@link #aboutRole}: the author of the work only
     * where the role is AUTHOR. The person who asked for the review is {@code Review.requestedById}. Null names no
     * person, so nobody gets the check as their own: it is about the work, or, where the practice is about a role,
     * the person was not known. It changes only when the person claims the account.
     */
    @Column(name = "about_account_id", updatable = false)
    private @Nullable Long aboutAccountId;

    /** Null exactly when {@link #aboutAccountId} is. UNKNOWN where an earlier release did not record the role. */
    @Column(name = "about_role", length = 32, updatable = false)
    private @Nullable String aboutRole;

    @Enumerated(EnumType.STRING)
    @Column(name = "outcome", nullable = false, length = 24, updatable = false)
    @RawCheckAccess
    private CheckOutcome outcome;

    @Column(name = "summary", columnDefinition = "TEXT")
    @RawCheckAccess
    private @Nullable String summary;

    @Column(name = "explanation", columnDefinition = "TEXT")
    @RawCheckAccess
    private @Nullable String explanation;

    /**
     * What the check rests on where no quote can show it: what a complete search did not find, why the practice does
     * not apply, and the open questions of a Could not determine. It holds words of the check and no quote. A
     * question names its quote by the ordinal of an {@link Evidence} row.
     */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "warrants", columnDefinition = "jsonb", updatable = false)
    @RawCheckAccess
    private @Nullable JsonNode warrants;

    /** The note that goes with the check's example quote. */
    @Column(name = "example_note", columnDefinition = "TEXT", updatable = false)
    @RawCheckAccess
    private @Nullable String exampleNote;

    /**
     * The one copy of the work that the check was read from, by its receipt, which can be gone before the check. Null
     * on a check that an earlier release recorded.
     */
    @Column(name = "evidence_copy_id", updatable = false)
    private @Nullable UUID evidenceCopyId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "facts", columnDefinition = "jsonb")
    @RawCheckAccess
    private @Nullable JsonNode facts;

    /**
     * The declared reads that the check rests on: those of its quotes, and those that a search or a check consulted
     * without a quote. Null withholds the check, because an earlier release left one of them unnamed.
     */
    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "source_kinds", columnDefinition = "text[]", updatable = false)
    @RawCheckAccess
    private String @Nullable [] recordedSourceKinds;

    @Default
    @ColumnDefault("1")
    @Column(name = "evidence_version", nullable = false, updatable = false)
    private short evidenceVersion = EvidenceVersion.CAPTURED;

    @Column(name = "recorded_at", nullable = false, updatable = false)
    private Instant recordedAt;

    /**
     * When a newer check replaced this one, where the stored checks cannot say so: an earlier release recorded it, or
     * the newer check is deleted. Every other replacement is computed. Set once, by the deletion.
     */
    @Column(name = "replaced_at", updatable = false)
    private @Nullable Instant replacedAt;

    /** When a release before the runs ended the check. Only a person's export reads it. */
    @Column(name = "ended_at", updatable = false)
    private @Nullable Instant endedAt;

    /** Why that release ended the check. Null exactly when {@link #endedAt} is. */
    @Column(name = "end_reason", length = 24, updatable = false)
    private @Nullable String endReason;

    /** {@link CheckFacts#carriesCapturedProof()} in SQL, for a query that names the check table {@code r}. */
    public static final String CAPTURED_PROOF_SQL = "(r.evidence_version=" + EvidenceVersion.CAPTURED
            + " AND r.summary IS NOT NULL AND r.explanation IS NOT NULL)";

    public About about() {
        return new About(aboutAccountId, aboutRole);
    }

    public @Nullable List<String> sourceKinds() {
        return recordedSourceKinds == null ? null : List.of(recordedSourceKinds);
    }

    /** True for migrated history, which stays read-only. */
    public boolean isMigratedHistory() {
        return evidenceVersion == EvidenceVersion.MIGRATED;
    }

    /** {@link CheckFacts#isAdmissibleProof()} of this record. */
    public boolean isAdmissibleProof() {
        return facts().isAdmissibleProof();
    }

    /** The facts that a read of checks needs, from this full record. */
    public CheckFacts facts() {
        return new CheckFacts(
                id,
                workspaceId,
                reviewId,
                practiceId,
                practiceVersionId,
                itemId,
                revision,
                about(),
                outcome,
                summary,
                isMigratedHistory(),
                recordedAt,
                explanation != null,
                sourceKinds());
    }
}
