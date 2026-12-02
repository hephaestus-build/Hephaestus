package de.tum.cit.aet.hephaestus.integration.submission;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * The course end of a workspace, which ends the time its project teams' submitted work is kept. It names no person.
 * Nothing in a workspace without a row has a course end.
 */
@Entity
@Table(name = "team_work_retention")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TeamWorkRetention {

    @Id
    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Column(name = "course_ends_on", nullable = false)
    private LocalDate courseEndsOn;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
