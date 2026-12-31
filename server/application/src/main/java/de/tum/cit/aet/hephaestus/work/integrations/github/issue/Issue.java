package de.tum.cit.aet.hephaestus.work.integrations.github.issue;

import de.tum.cit.aet.hephaestus.work.integrations.github.issuecomment.IssueComment;
import de.tum.cit.aet.hephaestus.work.integrations.github.issuetype.IssueType;
import de.tum.cit.aet.hephaestus.work.integrations.github.label.Label;
import de.tum.cit.aet.hephaestus.work.integrations.github.milestone.Milestone;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.BaseGitServiceEntity;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.DiscriminatorColumn;
import jakarta.persistence.DiscriminatorType;
import jakarta.persistence.DiscriminatorValue;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.Index;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.DynamicUpdate;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Entity
// An UPDATE names only the changed columns. Thus it names no unchanged key column, so the link trigger's BEFORE UPDATE
// takes no FOR UPDATE lock that blocks foreign-key writes to this row (database-migration.mdx). A save also never
// writes back a link that the erasure cleared after this row was read (#6188).
@DynamicUpdate
@Table(
        name = "issue",
        indexes = @Index(name = "idx_issue_closed_by_id", columnList = "closed_by_id"),
        uniqueConstraints = {
            // GitLab numbers issues and merge requests in separate sequences, so one id can name one of each.
            @UniqueConstraint(
                    name = "uq_issue_provider_type_native_id",
                    columnNames = {"provider_id", "issue_type", "native_id"}),
        })
@Inheritance(strategy = InheritanceType.SINGLE_TABLE)
@DiscriminatorColumn(name = "issue_type", discriminatorType = DiscriminatorType.STRING)
@DiscriminatorValue(value = "ISSUE")
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
public class Issue extends BaseGitServiceEntity {
    /** Categorical scheduling facts recorded by the SCM mirror; absent state remains unknown. */
    public Map<String, String> reviewState() {
        return state == null ? Map.of() : Map.of("state", state.name());
    }

    private int number;

    @NonNull
    @Enumerated(EnumType.STRING)
    private State state;

    @Setter(AccessLevel.NONE)
    @Column(columnDefinition = "text")
    private @Nullable String nativeState;

    @Setter(AccessLevel.NONE)
    private @Nullable Instant nativeStateObservedAt;

    /** A comment or review can be the first report of its parent. Only the provider supplies its native state. */
    public void observeNativeState(@Nullable String code, Instant observedAt) {
        nativeState = code;
        nativeStateObservedAt = code == null ? null : observedAt;
    }

    @Enumerated(EnumType.STRING)
    @Column(length = 32)
    private Issue.@Nullable StateReason stateReason;

    @NonNull
    @Column(length = 1024)
    private String title;

    @Column(columnDefinition = "TEXT")
    @ToString.Exclude
    private @Nullable String body;

    private @Nullable String htmlUrl;

    /**
     * Whether an erasure removed the row's authored text. Only the database writes it: it never clears, and the row
     * keeps its erased text on every later write (#6208).
     */
    @Column(name = "authored_text_erased", nullable = false, insertable = false, updatable = false)
    @ColumnDefault("false")
    @Setter(AccessLevel.NONE)
    private boolean authoredTextErased;

    private boolean isLocked;

    private @Nullable Instant closedAt;

    /** Who closed the work at {@link #closedAt}. Null for a merge and where no event named them. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(
            name = "closed_by_id",
            insertable = false,
            updatable = false,
            foreignKey = @ForeignKey(name = "fk_issue_closed_by"))
    @Setter(AccessLevel.NONE)
    @ToString.Exclude
    private @Nullable User closedBy;

    /** Who closed the work then. Work that was closed again since names only its last closer. */
    public @Nullable User closedByAt(Instant at) {
        return closedAt != null && closedAt.truncatedTo(ChronoUnit.SECONDS).equals(at.truncatedTo(ChronoUnit.SECONDS))
                ? closedBy
                : null;
    }

    private @Nullable Integer commentsCount;

    /** Null until GitLab reports a missing note or a whole read accounts for every note. */
    @Enumerated(EnumType.STRING)
    @Column(name = "discussion_unstored_notes", length = 16, insertable = false, updatable = false)
    private @Nullable UnstoredNotes discussionUnstoredNotes;

    public boolean hasUnstoredNotes() {
        return discussionUnstoredNotes != null && discussionUnstoredNotes != UnstoredNotes.NONE;
    }

    public enum UnstoredNotes {
        NONE,
        INTERNAL,
        REFUSED;

        /** Failure to store a visible note takes precedence over a note hidden from feedback readers. */
        public static UnstoredNotes observed(boolean internal, boolean refused) {
            if (refused) return REFUSED;
            return internal ? INTERNAL : NONE;
        }
    }

    /**
     * Timestamp of the last successful sync for this issue/PR and its associated data.
     * <p>
     * This is ETL infrastructure used by the sync engine to track when this issue
     * (and its comments) or pull request (and its reviews, review comments) was last
     * synchronized via GraphQL. Used to implement incremental sync and detect stale data.
     * <p>
     * Updated by the GitHub sync processors after successfully syncing all related entities.
     */
    private @Nullable Instant lastSyncAt;

    // Retain source ids for item and activity references. Sync can clear a tombstone when an item reappears.
    // Read-specific filtering is defined in ADR 0024.
    @Column(name = "deleted_at")
    private @Nullable Instant deletedAt;

    /** A retired row keeps its native ID and history. Only the current row can be found by number. */
    @Column(nullable = false)
    @ColumnDefault("false")
    @Setter(AccessLevel.NONE)
    private boolean retired;

    /** The caller holds the row lock until the replacement is stored in the same transaction. */
    public void retire() {
        if (deletedAt == null || hiddenAsConfidential) {
            throw new IllegalStateException("Only a deleted item can give up its number");
        }
        retired = true;
    }

    /** Only a newer public version can clear this tombstone. A list of issue numbers cannot. */
    @Column(name = "hidden_as_confidential", nullable = false, insertable = false, updatable = false)
    @ColumnDefault("false")
    @Setter(AccessLevel.NONE)
    private boolean hiddenAsConfidential;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "author_id")
    @ToString.Exclude
    private @Nullable User author;

    @ManyToMany
    @JoinTable(
            name = "issue_label",
            joinColumns = @JoinColumn(name = "issue_id"),
            inverseJoinColumns = @JoinColumn(name = "label_id"))
    @ToString.Exclude
    private Set<Label> labels = new HashSet<>();

    @ManyToMany
    @JoinTable(
            name = "issue_assignee",
            joinColumns = @JoinColumn(name = "issue_id"),
            inverseJoinColumns = @JoinColumn(name = "user_id"))
    @ToString.Exclude
    private Set<User> assignees = new HashSet<>();

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "milestone_id")
    @ToString.Exclude
    private @Nullable Milestone milestone;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "repository_id")
    private @Nullable Repository repository;

    @OneToMany(mappedBy = "issue", cascade = CascadeType.REMOVE, orphanRemoval = true)
    @ToString.Exclude
    private Set<IssueComment> comments = new HashSet<>();

    public @Nullable Repository getRepository() {
        return repository;
    }

    public Repository requireRepository() {
        if (repository == null) {
            throw new IllegalStateException("Issue has no repository");
        }
        return repository;
    }

    /**
     * The parent issue if this is a sub-issue. Null if this is a top-level issue.
     * Maps to GitHub's Issue.parent GraphQL field.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "parent_issue_id")
    @ToString.Exclude
    private @Nullable Issue parentIssue;

    /**
     * Sub-issues of this issue. Empty if this issue has no children.
     * Maps to GitHub's Issue.subIssues GraphQL connection.
     */
    @OneToMany(mappedBy = "parentIssue")
    @ToString.Exclude
    private Set<Issue> subIssues = new HashSet<>();

    /**
     * Total number of sub-issues (from GitHub's sub_issues_summary.total).
     * This is a denormalized count for efficient querying without loading all
     * sub-issues.
     */
    private @Nullable Integer subIssuesTotal;

    /**
     * Number of completed sub-issues (from GitHub's sub_issues_summary.completed).
     * A sub-issue is considered completed when its state is CLOSED.
     */
    private @Nullable Integer subIssuesCompleted;

    /**
     * Percentage of sub-issues completed (from GitHub's
     * sub_issues_summary.percent_completed).
     * Value between 0 and 100. Null if no sub-issues exist.
     */
    private @Nullable Integer subIssuesPercentCompleted;

    /**
     * The issue type (category) for this issue.
     * Managed at the organization level in GitHub.
     * Maps to GitHub's Issue.issueType GraphQL field.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "issue_type_id")
    @ToString.Exclude
    private @Nullable IssueType issueType;

    /**
     * Issues that block this issue from being worked on or completed.
     * Maps to GitHub's Issue.blockedBy GraphQL connection.
     * When this issue is blocked, blockedBy contains the blockers.
     */
    @ManyToMany
    @JoinTable(
            name = "issue_blocking",
            joinColumns = @JoinColumn(name = "blocked_issue_id"),
            inverseJoinColumns = @JoinColumn(name = "blocking_issue_id"))
    @ToString.Exclude
    private Set<Issue> blockedBy = new HashSet<>();

    /**
     * Issues that this issue is blocking.
     * Maps to GitHub's Issue.blocking GraphQL connection.
     * When this issue blocks others, blocking contains the blocked issues.
     */
    @ManyToMany(mappedBy = "blockedBy")
    @ToString.Exclude
    private Set<Issue> blocking = new HashSet<>();

    public enum State {
        OPEN,
        CLOSED,
        /** Pull request was merged. Only applicable to PullRequest entities, never to Issues. */
        MERGED,
    }

    /**
     * Reason for the issue's current state. Maps to GitHub GraphQL IssueClosedStateReason.
     *
     * @see <a href="https://docs.github.com/en/graphql/reference/enums#issueclosedstatereason">GitHub IssueClosedStateReason</a>
     */
    public enum StateReason {
        /** Issue was completed/resolved. */
        COMPLETED,
        /** Issue was closed as a duplicate of another issue. */
        DUPLICATE,
        /** Issue was closed as not planned/won't fix. */
        NOT_PLANNED,
        /** Issue was reopened from a closed state. */
        REOPENED,
        /** Unknown or unmapped state reason (fallback for forward compatibility). */
        UNKNOWN,
    }

    public boolean isOpen() {
        return state == State.OPEN;
    }

    public boolean isPullRequest() {
        return false;
    }

    /**
     * Adds a label to this issue and maintains bidirectional consistency.
     *
     * @param label the label to add
     */
    public void addLabel(Label label) {
        if (label != null) {
            this.labels.add(label);
            label.getIssues().add(this);
        }
    }

    /**
     * Removes a label from this issue and maintains bidirectional consistency.
     *
     * @param label the label to remove
     */
    public void removeLabel(Label label) {
        if (label != null) {
            this.labels.remove(label);
            label.getIssues().remove(this);
        }
    }

    /**
     * Adds an assignee to this issue and maintains bidirectional consistency.
     *
     * @param assignee the user to add as assignee
     */
    public void addAssignee(User assignee) {
        if (assignee != null) {
            this.assignees.add(assignee);
        }
    }

    /**
     * Adds a comment to this issue and maintains bidirectional consistency.
     *
     * @param comment the comment to add
     */
    public void addComment(IssueComment comment) {
        if (comment != null) {
            this.comments.add(comment);
            comment.setIssue(this);
        }
    }
}
