package de.tum.cit.aet.hephaestus.reviews.model;

import de.tum.cit.aet.hephaestus.reviews.spi.RawObservationAccess;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEndReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.Severity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Builder.Default;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import tools.jackson.databind.JsonNode;

@Entity
@Table(
        name = "result",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_result_workspace",
                    columnNames = {"id", "workspace_id"}),
            @UniqueConstraint(
                    name = "uk_result_assignment",
                    columnNames = {"id", "practice_id", "item_id", "workspace_id"}),
            @UniqueConstraint(
                    name = "uk_result_developer",
                    columnNames = {"id", "person_account_id", "workspace_id"})
        })
@Getter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@RawObservationAccess
@NamedInterface(name = "model", propagate = false)
public class Result {

    @Id
    @RawObservationAccess
    @Column(name = "id", nullable = false)
    private UUID id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Column(name = "review_id", nullable = false)
    private UUID reviewId;

    @Column(name = "practice_id", nullable = false)
    private long practiceId;

    @Column(name = "practice_version_id")
    private @Nullable Long practiceVersionId;

    @Column(name = "item_id", nullable = false)
    private long itemId;

    @Column(name = "item_kind", nullable = false, length = 64, updatable = false)
    private String itemKind;

    @Column(name = "item_path", columnDefinition = "TEXT", updatable = false)
    private @Nullable String itemPath;

    @Column(name = "item_version", columnDefinition = "TEXT")
    private @Nullable String itemVersion;

    @Column(name = "person_account_id")
    private @Nullable Long developerId;

    /**
     * Its review's lineage: a later result ends it only from the same lineage. Null for the no-setup lineage. A
     * database trigger holds it equal to the review's.
     */
    @Column(name = "lineage_setup_id", columnDefinition = "UUID", updatable = false)
    private @Nullable UUID lineageSetupId;

    @Enumerated(EnumType.STRING)
    @Column(name = "outcome", nullable = false, length = 24)
    @RawObservationAccess
    private ResultOutcome outcome;

    @Enumerated(EnumType.STRING)
    @Column(name = "severity", length = 16)
    @RawObservationAccess
    private @Nullable Severity severity;

    @Column(name = "summary", length = 255)
    @RawObservationAccess
    private @Nullable String summary;

    @Column(name = "explanation", columnDefinition = "TEXT")
    @RawObservationAccess
    private @Nullable String explanation;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "evidence", columnDefinition = "jsonb")
    @RawObservationAccess
    private @Nullable JsonNode evidence;

    /**
     * The one copy of the work that the result was read from, by its receipt, which can be gone before the result. Null
     * on a result that an earlier release recorded.
     */
    @Column(name = "evidence_copy_id", updatable = false)
    private @Nullable UUID evidenceCopyId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "example", columnDefinition = "jsonb")
    @RawObservationAccess
    private @Nullable JsonNode example;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "coverage", columnDefinition = "jsonb")
    @RawObservationAccess
    private @Nullable JsonNode coverage;

    /**
     * The {@linkplain EvidenceSources#sourceKinds source kinds that the result rests on}, recorded when the result
     * is written, so a read that authorizes many results does not load their evidence. Null when one of them is not
     * named, and on a row that an earlier release wrote: such a result is authorized from its full record.
     */
    @Getter(AccessLevel.NONE)
    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "source_kinds", columnDefinition = "text[]")
    @RawObservationAccess
    private String @Nullable [] recordedSourceKinds;

    /** The citations of this result's evidence, its open questions and its example. Authorization reads their sources. */
    public List<JsonNode> citations() {
        return EvidenceSources.citations(evidence, example);
    }

    /** The recorded kinds, or the kinds of this full record when an earlier release wrote the row without them. */
    public @Nullable List<String> sourceKinds() {
        return recordedSourceKinds != null
                ? List.of(recordedSourceKinds)
                : EvidenceSources.sourceKinds(evidence, example);
    }

    /** The facts that a read of results needs, from this full record. */
    public ResultFacts facts() {
        return new ResultFacts(
                id,
                workspaceId,
                reviewId,
                practiceId,
                practiceVersionId,
                itemId,
                itemVersion,
                developerId,
                outcome,
                severity,
                summary,
                isMigratedHistory(),
                recordedAt,
                endedAt,
                endReason,
                explanation != null,
                evidence != null,
                coverage != null,
                sourceKinds());
    }

    @PrePersist
    void recordSourceKinds() {
        var kinds = EvidenceSources.sourceKinds(evidence, example);
        recordedSourceKinds = kinds == null ? null : kinds.toArray(String[]::new);
    }

    @Default
    @ColumnDefault("1")
    @Column(name = "evidence_version", nullable = false)
    private short evidenceVersion = EvidenceVersion.CAPTURED;

    /** {@link ResultFacts#carriesCapturedProof()} in SQL, for a query that names the result table {@code r}. */
    public static final String CAPTURED_PROOF_SQL = "(r.evidence_version=" + EvidenceVersion.CAPTURED
            + " AND r.summary IS NOT NULL AND r.explanation IS NOT NULL AND r.evidence IS NOT NULL"
            + " AND r.coverage IS NOT NULL)";

    /** True for migrated history, which stays read-only. */
    public boolean isMigratedHistory() {
        return evidenceVersion == EvidenceVersion.MIGRATED;
    }

    /** {@link ResultFacts#isAdmissibleProof()} of this record, without reading its source kinds. */
    public boolean isAdmissibleProof() {
        boolean captured = ResultFacts.capturedProof(
                isMigratedHistory(), summary, explanation != null, evidence != null, coverage != null);
        return ResultFacts.admissibleProof(captured, practiceVersionId, itemVersion);
    }

    @Column(name = "recorded_at", nullable = false)
    private Instant recordedAt;

    @Column(name = "ended_at")
    private @Nullable Instant endedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "end_reason", length = 24)
    @RawObservationAccess
    private @Nullable ResultEndReason endReason;

    public void end(ResultEndReason reason, Instant at) {
        if (endedAt != null) {
            throw new IllegalStateException("Result already ended");
        }
        if (at.isBefore(recordedAt)) {
            throw new IllegalArgumentException("End time precedes result");
        }
        endedAt = at;
        endReason = reason;
    }
}
