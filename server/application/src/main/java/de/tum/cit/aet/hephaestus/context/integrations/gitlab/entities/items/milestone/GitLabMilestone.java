package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.milestone;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabWord;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.Group;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Converter;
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
import org.hibernate.annotations.ColumnDefault;
import org.jspecify.annotations.Nullable;

/** A milestone of exactly one project or one group. */
@Entity(name = "GitLabMilestone")
@Table(
        schema = "gitlab",
        name = "milestone",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uq_milestone",
                        columnNames = {"server_id", "native_id"}))
@Getter
@Setter
@NoArgsConstructor
@ToString
public class GitLabMilestone {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private long serverId;

    private @Nullable Long nativeId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "project_id", foreignKey = @ForeignKey(name = "fk_milestone_project"))
    @ToString.Exclude
    private @Nullable Project project;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "group_id", foreignKey = @ForeignKey(name = "fk_milestone_group"))
    @ToString.Exclude
    private @Nullable Group group;

    private @Nullable Integer iid;

    private @Nullable String title;

    @Column(columnDefinition = "TEXT")
    private @Nullable String description;

    @Convert(converter = StateWord.class)
    @Column(length = 16)
    private @Nullable State state;

    private @Nullable Instant dueOn;

    @Column(columnDefinition = "TEXT")
    private @Nullable String webUrl;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "creator_id", foreignKey = @ForeignKey(name = "fk_milestone_creator"))
    @ToString.Exclude
    private @Nullable ProviderUser creator;

    /** The database sets and keeps it. A writer cannot take it back. */
    @Column(nullable = false, insertable = false, updatable = false)
    @ColumnDefault("false")
    private boolean authoredTextErased;

    private @Nullable Instant createdAt;
    private @Nullable Instant updatedAt;
    private @Nullable Instant lastSyncAt;

    public enum State {
        ACTIVE,
        CLOSED,
    }

    @Converter
    static class StateWord extends GitLabWord<State> {
        StateWord() {
            super(State.class);
        }
    }
}
