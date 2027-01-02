package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serializable;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.ColumnDefault;

/** What a workspace set for one of its groups. */
@Entity
@Table(schema = "gitlab", name = "workspace_group_settings")
@IdClass(WorkspaceGroupSettings.Key.class)
@Getter
@Setter
@NoArgsConstructor
public class WorkspaceGroupSettings {

    @Id
    private long workspaceId;

    @Id
    private long groupId;

    @Column(nullable = false)
    @ColumnDefault("false")
    private boolean hidden;

    public record Key(long workspaceId, long groupId) implements Serializable {}
}
