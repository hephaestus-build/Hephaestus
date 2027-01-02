package de.tum.cit.aet.hephaestus.reviews.findings.model;

import de.tum.cit.aet.hephaestus.reviews.review.spi.RawCheckAccess;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;
import org.springframework.modulith.NamedInterface;

/** A review looked for a known problem and proved it absent. Silence alone creates no row. */
@Entity
@Immutable
@IdClass(ProblemAbsence.Key.class)
@RawCheckAccess
@Table(name = "problem_absence", indexes = @Index(name = "idx_absence_problem", columnList = "workspace_id,problem_id"))
@Getter
@NoArgsConstructor
@AllArgsConstructor
@NamedInterface(name = "model", propagate = false)
public class ProblemAbsence {
    public record Key(UUID checkId, UUID problemId) implements Serializable {}

    @Id
    @Column(name = "check_id", nullable = false, updatable = false)
    private UUID checkId;

    @Id
    @Column(name = "problem_id", nullable = false, updatable = false)
    private UUID problemId;

    @Column(name = "workspace_id", nullable = false, updatable = false)
    private long workspaceId;
}
