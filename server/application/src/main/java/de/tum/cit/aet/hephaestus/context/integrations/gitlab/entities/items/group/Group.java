package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.common.BaseGitServiceEntity;
import jakarta.persistence.Column;
import jakarta.persistence.ConstraintMode;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;
import org.jspecify.annotations.Nullable;

/** A GitLab group at any depth. The root group of a connection has no stored parent. */
@Entity
@Table(
        schema = "gitlab",
        name = "\"group\"",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uq_group",
                        columnNames = {"connection_id", "native_id"}))
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
public class Group extends BaseGitServiceEntity {

    @Column(name = "workspace_id", nullable = false, updatable = false)
    private long workspaceId;

    @Column(name = "connection_id", nullable = false, updatable = false)
    private long connectionId;

    @ManyToOne(fetch = FetchType.LAZY)
    // The baseline enforces the connection, the workspace and the group together with fk_group_parent_group.
    @JoinColumn(name = "parent_group_id", foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
    @ToString.Exclude
    private @Nullable Group parentGroup;

    /** The complete path, with every group above. */
    @Column(length = 512, nullable = false)
    private String fullPath;

    private @Nullable String name;

    @Column(columnDefinition = "TEXT")
    private @Nullable String description;

    @Column(columnDefinition = "TEXT")
    private @Nullable String webUrl;

    private @Nullable String avatarUrl;

    @Column(length = 16)
    private @Nullable String visibility;

    private @Nullable Instant lastSyncAt;
}
