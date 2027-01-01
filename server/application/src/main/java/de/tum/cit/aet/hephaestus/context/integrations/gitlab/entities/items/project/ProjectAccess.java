package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serializable;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * One person who can open a connected project, as the last complete list of its readers showed.
 * The database functions of the readers write the rows. Nothing writes them through this entity.
 */
@Entity
@Table(schema = "gitlab", name = "project_access")
@IdClass(ProjectAccess.Key.class)
@Getter
@NoArgsConstructor
public class ProjectAccess {

    @Id
    @Column(updatable = false)
    private long connectedProjectId;

    @Id
    @Column(updatable = false)
    private long readerNativeId;

    @Column(nullable = false, updatable = false)
    private long workspaceId;

    @Column(nullable = false, updatable = false)
    private long serverId;

    public record Key(long connectedProjectId, long readerNativeId) implements Serializable {}
}
