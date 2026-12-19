package de.tum.cit.aet.hephaestus.reviews.practices.review.model;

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

/**
 * Links a team observation, a {@code result} with no person, to the project team that submitted its work (ADR 0165).
 * The team is a plain id because Practice Review does not depend on the project module: the database checks it through
 * the result's item and its subject key at insert, refuses every change, and deletes the link with its result.
 */
@Entity
@RawObservationAccess
@Table(
        name = "team_result",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uk_team_result_team",
                        columnNames = {"result_id", "team_id", "workspace_id"}),
        indexes = {
            @Index(name = "idx_team_result_team", columnList = "workspace_id, team_id"),
            @Index(name = "idx_team_result_result", columnList = "result_id, workspace_id")
        })
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TeamResult {

    @Id
    @Column(name = "result_id", nullable = false, updatable = false, columnDefinition = "UUID")
    private UUID resultId;

    @Column(name = "team_id", nullable = false, updatable = false, columnDefinition = "UUID")
    private UUID teamId;

    @Column(name = "workspace_id", nullable = false, updatable = false)
    private long workspaceId;
}
