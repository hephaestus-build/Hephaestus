package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serializable;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** The GitHub organization that supplies the roster of a workspace. */
@IdClass(WorkspaceOrganization.Key.class)
@Entity
@Table(schema = "github", name = "workspace_organization")
@Getter
@NoArgsConstructor
class WorkspaceOrganization {
    @Id
    private long workspaceId;

    @Id
    private long connectionId;

    private long organizationId;

    public record Key(long workspaceId, long connectionId) implements Serializable {}
}
