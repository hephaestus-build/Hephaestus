package de.tum.cit.aet.hephaestus.work.integration.submission;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serial;
import java.io.Serializable;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * The end of one team project's work, inside the workspace's end ({@link TeamWorkRetention}), which stays the ceiling.
 * It names no person. A team project without a row ends its work at the workspace's end.
 */
@Entity
@Table(name = "team_project_work_end")
@IdClass(TeamProjectWorkEnd.Key.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TeamProjectWorkEnd {

    @Id
    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Id
    @Column(name = "team_id", nullable = false)
    private UUID teamId;

    @Column(name = "ends_on", nullable = false)
    private LocalDate endsOn;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Getter
    @EqualsAndHashCode
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    @AllArgsConstructor
    public static class Key implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;

        private long workspaceId;
        // Hibernate fills the key through the no-argument constructor.
        private @Nullable UUID teamId;
    }
}
