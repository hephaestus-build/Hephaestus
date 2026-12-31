package de.tum.cit.aet.hephaestus.reviews.model;

import de.tum.cit.aet.hephaestus.reviews.spi.RawObservationAccess;
import de.tum.cit.aet.hephaestus.reviews.spi.Severity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.io.Serializable;
import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import tools.jackson.databind.JsonNode;

/**
 * What one result says about one problem: seen at the result's revision, with the words and the severity of that
 * review, or not seen. A problem's state is computed from its sightings and is never stored.
 */
@Entity
@Immutable
@IdClass(Sighting.Key.class)
@RawObservationAccess
@Table(
        name = "sighting",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uk_sighting_problem",
                        columnNames = {"result_id", "workspace_id", "problem_id"}),
        indexes = @Index(name = "idx_sighting_problem", columnList = "workspace_id,problem_id"))
@Getter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@NamedInterface(name = "model", propagate = false)
public class Sighting {

    /** One sighting for each problem in a result. */
    public record Key(UUID resultId, UUID problemId) implements Serializable {}

    @Id
    @Column(name = "result_id", nullable = false, updatable = false)
    private UUID resultId;

    @Id
    @Column(name = "problem_id", nullable = false, updatable = false)
    private UUID problemId;

    @Column(name = "workspace_id", nullable = false, updatable = false)
    private long workspaceId;

    @Column(name = "seen", nullable = false, updatable = false)
    private boolean seen;

    /** The problem's place among the problems of its result. Null when it was not seen. */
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
