package de.tum.cit.aet.hephaestus.mentor.practices.advice;

import de.tum.cit.aet.hephaestus.reviews.practices.spi.RawObservationAccess;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

/**
 * A team decision record that a team guidance revision read. The decision is a plain id, because Practice Review does
 * not depend on the project module; the database checks it at insert.
 */
@Entity
@Immutable
@RawObservationAccess
@Table(
        name = "team_advice_decision_source",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uk_team_advice_decision_source_ref",
                        columnNames = {"revision_id", "decision_id"}),
        indexes =
                @Index(
                        name = "idx_team_advice_decision_source_revision",
                        columnList = "revision_id, team_id, workspace_id"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TeamAdviceDecisionSource {

    @Id
    @RawObservationAccess.Metadata
    @Column(name = "id", nullable = false, columnDefinition = "UUID")
    private UUID id;

    @RawObservationAccess.Metadata
    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @RawObservationAccess.Metadata
    @Column(name = "team_id", nullable = false, columnDefinition = "UUID")
    private UUID teamId;

    @RawObservationAccess.Metadata
    @Column(name = "revision_id", nullable = false, columnDefinition = "UUID")
    private UUID revisionId;

    @RawObservationAccess.Metadata
    @Column(name = "decision_id", nullable = false, columnDefinition = "UUID")
    private UUID decisionId;
}
