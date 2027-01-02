package de.tum.cit.aet.hephaestus.reviews.findings.model;

import de.tum.cit.aet.hephaestus.reviews.checks.spi.RawCheckAccess;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.Severity;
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
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Builder.Default;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import tools.jackson.databind.JsonNode;

/** What one review found. A problem can recur in findings of later reviews. */
@Entity
@Immutable
@RawCheckAccess
@Table(
        name = "finding",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uk_finding_problem",
                        columnNames = {"check_id", "workspace_id", "problem_id"}),
        indexes = @Index(name = "idx_finding_problem", columnList = "workspace_id,problem_id"))
@Getter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@NamedInterface(name = "model", propagate = false)
public class Finding {

    public record ForProblem(UUID checkId, UUID problemId) {}

    @Id
    @Default
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id = UUID.randomUUID();

    @Column(name = "check_id", nullable = false, updatable = false)
    private UUID checkId;

    @Column(name = "problem_id", updatable = false)
    private @Nullable UUID problemId;

    public UUID requireProblemId() {
        return Objects.requireNonNull(problemId);
    }

    @Column(name = "workspace_id", nullable = false, updatable = false)
    private long workspaceId;

    @Column(name = "position", updatable = false)
    private @Nullable Integer position;

    @Enumerated(EnumType.STRING)
    @Column(name = "severity", length = 16, updatable = false)
    private @Nullable Severity severity;

    @Column(name = "statement", columnDefinition = "TEXT", updatable = false)
    private @Nullable String statement;

    @Column(name = "explanation", columnDefinition = "TEXT", updatable = false)
    private @Nullable String explanation;

    /** Why the problem belongs to this work, or what a complete search did not find: a {@code ClaimBasis}. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "basis", columnDefinition = "jsonb", updatable = false)
    private @Nullable JsonNode basis;

    @Column(name = "next_step", columnDefinition = "TEXT", updatable = false)
    private @Nullable String nextStep;
}
