package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.common.BaseGitServiceEntity;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.RepositoryRef;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.Group;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;
import org.hibernate.annotations.ColumnDefault;
import org.jspecify.annotations.Nullable;

/**
 * A GitLab project. Its id is the id of its Git repository, which the database gives on the insert, so that commits
 * name the same row for every tool.
 */
@Entity
@Table(
        schema = "gitlab",
        name = "project",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uq_project",
                    columnNames = {"server_id", "native_id"}),
            @UniqueConstraint(
                    name = "uq_project_path",
                    columnNames = {"server_id", "path_with_namespace"})
        })
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
public class Project extends BaseGitServiceEntity {

    /** The group that holds the project, at any depth. Empty for a project in a personal namespace. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "group_id", foreignKey = @ForeignKey(name = "fk_project_group"))
    @ToString.Exclude
    private @Nullable Group group;

    @Column(length = 512, nullable = false)
    private String pathWithNamespace;

    private @Nullable String name;

    @Column(columnDefinition = "TEXT")
    private @Nullable String description;

    @Column(columnDefinition = "TEXT")
    private @Nullable String webUrl;

    private @Nullable String defaultBranch;

    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    private @Nullable ProjectVisibility visibility;

    private boolean archived;

    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    private @Nullable ProjectFeatureAccess issuesAccess;

    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    private @Nullable ProjectFeatureAccess mergeRequestsAccess;

    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    private @Nullable ProjectFeatureAccess repositoryAccess;

    private @Nullable Instant featureAccessReadAt;

    private @Nullable Instant metadataObservedAt;

    /** The database functions of the readers own both columns. */
    @Column(insertable = false, updatable = false)
    @Setter(AccessLevel.NONE)
    private @Nullable Instant readersListedAt;

    @Column(nullable = false, insertable = false, updatable = false)
    @ColumnDefault("0")
    @Setter(AccessLevel.NONE)
    private long readersGeneration;

    private @Nullable Instant lastSyncAt;

    /** What an event names the project by. */
    public RepositoryRef ref() {
        return new RepositoryRef(getId(), pathWithNamespace, defaultBranch == null ? "main" : defaultBranch);
    }
}
