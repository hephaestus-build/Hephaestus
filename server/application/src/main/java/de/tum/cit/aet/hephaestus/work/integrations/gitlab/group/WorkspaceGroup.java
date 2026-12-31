package de.tum.cit.aet.hephaestus.work.integrations.gitlab.group;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.jspecify.annotations.Nullable;

/** The workspace that holds a root group. At most one workspace holds a group, and a connection has one group. */
@Entity
@Table(
        schema = "gitlab",
        name = "workspace_group",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uk_workspace_group_connection",
                        columnNames = {"workspace_id", "connection_id"}))
@Getter
@Setter
@NoArgsConstructor
public class WorkspaceGroup {

    @Id
    @Column(name = "group_id")
    private Long groupId;

    private long workspaceId;

    private @Nullable Long connectionId;

    public WorkspaceGroup(long groupId, long workspaceId, @Nullable Long connectionId) {
        this.groupId = groupId;
        this.workspaceId = workspaceId;
        this.connectionId = connectionId;
    }
}
