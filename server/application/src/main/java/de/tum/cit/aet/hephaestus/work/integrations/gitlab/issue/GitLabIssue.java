package de.tum.cit.aet.hephaestus.work.integrations.gitlab.issue;

import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabWord;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabWork;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.UnstoredNotes;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.label.GitLabLabel;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.milestone.GitLabMilestone;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.Project;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.BaseGitServiceEntity;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Converter;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;
import org.hibernate.annotations.ColumnDefault;
import org.jspecify.annotations.Nullable;

/**
 * An issue or another work item of a project. A row without a title was only named by another item and waits for its
 * first read.
 */
@Entity(name = "GitLabIssue")
@Table(
        schema = "gitlab",
        name = "issue",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uq_issue",
                        columnNames = {"provider_id", "native_id"}))
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
public class GitLabIssue extends BaseGitServiceEntity implements GitLabWork {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "project_id", foreignKey = @ForeignKey(name = "fk_issue_project"))
    @ToString.Exclude
    private Project project;

    private int iid;

    /** GitLab's name of the work item type, such as Issue, Task or Incident. */
    @Column(length = 128)
    private @Nullable String type;

    @Column(length = 1024)
    private @Nullable String title;

    @Column(columnDefinition = "TEXT")
    private @Nullable String description;

    @Column(columnDefinition = "TEXT")
    private @Nullable String webUrl;

    @Convert(converter = StateWord.class)
    @Column(length = 16)
    private @Nullable State state;

    private @Nullable Instant stateObservedAt;

    @Column(nullable = false)
    @ColumnDefault("false")
    private boolean closedAsDuplicate;

    @Column(nullable = false)
    @ColumnDefault("false")
    private boolean confidential;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "author_id", foreignKey = @ForeignKey(name = "fk_issue_author"))
    @ToString.Exclude
    private @Nullable User author;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "closed_by_id", foreignKey = @ForeignKey(name = "fk_issue_closed_by"))
    @ToString.Exclude
    private @Nullable User closedBy;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "parent_issue_id", foreignKey = @ForeignKey(name = "fk_issue_parent_issue"))
    @ToString.Exclude
    private @Nullable GitLabIssue parentIssue;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "milestone_id", foreignKey = @ForeignKey(name = "fk_issue_milestone"))
    @ToString.Exclude
    private @Nullable GitLabMilestone milestone;

    private @Nullable Integer userNotesCount;
    private @Nullable Integer childItemsTotal;
    private @Nullable Integer childItemsClosed;

    private @Nullable Boolean discussionsReadWhole;

    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    private @Nullable UnstoredNotes discussionsUnstoredNotes;

    private @Nullable Instant discussionsObservedAt;

    /** The database sets and keeps it. A writer cannot take it back. */
    @Column(nullable = false, insertable = false, updatable = false)
    @ColumnDefault("false")
    private boolean authoredTextErased;

    private @Nullable Instant closedAt;
    private @Nullable Instant readWholeAt;
    private @Nullable Instant lastSyncAt;
    private @Nullable Instant deletedAt;

    @ManyToMany
    @JoinTable(
            schema = "gitlab",
            name = "issue_assignee",
            joinColumns = @JoinColumn(name = "issue_id"),
            foreignKey = @ForeignKey(name = "fk_issue_assignee_issue"),
            inverseJoinColumns = @JoinColumn(name = "user_id"),
            inverseForeignKey = @ForeignKey(name = "fk_issue_assignee_user"))
    @ToString.Exclude
    private Set<User> assignees = new HashSet<>();

    @ManyToMany
    @JoinTable(
            schema = "gitlab",
            name = "issue_label",
            joinColumns = @JoinColumn(name = "issue_id"),
            foreignKey = @ForeignKey(name = "fk_issue_label_issue"),
            inverseJoinColumns = @JoinColumn(name = "label_id"),
            inverseForeignKey = @ForeignKey(name = "fk_issue_label_label"))
    @ToString.Exclude
    private Set<GitLabLabel> labels = new HashSet<>();

    /** The issues that block this one. */
    @ManyToMany
    @JoinTable(
            schema = "gitlab",
            name = "issue_blocking",
            joinColumns = @JoinColumn(name = "blocked_issue_id"),
            foreignKey = @ForeignKey(name = "fk_issue_blocking_blocked_issue"),
            inverseJoinColumns = @JoinColumn(name = "blocking_issue_id"),
            inverseForeignKey = @ForeignKey(name = "fk_issue_blocking_blocking_issue"))
    @ToString.Exclude
    private Set<GitLabIssue> blockedBy = new HashSet<>();

    public enum State {
        OPENED,
        CLOSED,
        LOCKED;

        /** The state that GitLab's {@code word} names. No word, or an unknown one, is an open issue. */
        public static State of(@Nullable String word) {
            return switch (word == null ? "" : word.toLowerCase(Locale.ROOT)) {
                case "closed" -> CLOSED;
                case "locked" -> LOCKED;
                default -> OPENED;
            };
        }
    }

    @Converter
    static class StateWord extends GitLabWord<State> {
        StateWord() {
            super(State.class);
        }
    }

    public boolean hasUnstoredNotes() {
        return discussionsUnstoredNotes != null && discussionsUnstoredNotes != UnstoredNotes.NONE;
    }
}
