package de.tum.cit.aet.hephaestus.work.workspace;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** Reserves an organization even if the upgrade could not identify its original connection. */
@Entity
@Table(name = "workspace_organization")
@Getter
@NoArgsConstructor
class WorkspaceOrganization {
    @Id
    private Long organizationId;

    private long workspaceId;
    private @Nullable Long connectionId;
}
