package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.label;

import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.Group;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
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

/**
 * A label of a project or of a group. A label that a group above the connected one holds has neither. GitLab's id is
 * empty until the first complete list of labels gives it.
 */
@Entity(name = "GitLabLabel")
@Table(
        schema = "gitlab",
        name = "label",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uq_label",
                        columnNames = {"server_id", "native_id"}))
@Getter
@Setter
@NoArgsConstructor
@ToString
public class GitLabLabel {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private long serverId;

    private @Nullable Long nativeId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "project_id", foreignKey = @ForeignKey(name = "fk_label_project"))
    @ToString.Exclude
    private @Nullable Project project;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "group_id", foreignKey = @ForeignKey(name = "fk_label_group"))
    @ToString.Exclude
    private @Nullable Group group;

    @Column(nullable = false)
    private String name;

    private @Nullable String color;

    @Column(columnDefinition = "TEXT")
    private @Nullable String description;

    private @Nullable Instant createdAt;
    private @Nullable Instant updatedAt;
    private @Nullable Instant lastSyncAt;
}
