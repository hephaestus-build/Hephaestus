package de.tum.cit.aet.hephaestus.workspaces.project;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.jspecify.annotations.Nullable;

@Entity
@Table(
        name = "project_team_placement",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uk_project_team_placement_key",
                        columnNames = {"workspace_id", "provider_registration_id", "identifier"}),
        indexes = {
            @Index(name = "idx_project_team_placement_team", columnList = "team_id, workspace_id"),
            @Index(name = "idx_project_team_placement_pending", columnList = "provider_registration_id, identifier"),
            @Index(name = "idx_project_team_placement_applied", columnList = "applied_account_id")
        })
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ProjectTeamPlacement {

    @Id
    @Column(name = "id", nullable = false, columnDefinition = "UUID")
    private UUID id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Column(name = "team_id", nullable = false)
    private UUID teamId;

    @Column(name = "provider_registration_id", nullable = false, length = 64)
    private String providerRegistrationId;

    @Column(name = "identifier", nullable = false, length = 64)
    private String identifier;

    @ColumnDefault("clock_timestamp()")
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "applied_at")
    private @Nullable Instant appliedAt;

    @Column(name = "applied_account_id")
    private @Nullable Long appliedAccountId;
}
