package de.tum.cit.aet.hephaestus.work.integrations.github.issue;

import de.tum.cit.aet.hephaestus.work.integrations.github.issuetype.IssueType;
import jakarta.persistence.AssociationOverride;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.util.HashSet;
import java.util.Set;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;
import org.hibernate.annotations.DynamicUpdate;
import org.jspecify.annotations.Nullable;

@Entity
// An UPDATE names only the changed columns. Thus it names no unchanged key column, so the link trigger's BEFORE UPDATE
// takes no FOR UPDATE lock that blocks foreign-key writes to this row (database-migration.mdx). A save also never
// writes back a link that the erasure cleared after this row was read (#6188).
@DynamicUpdate
@Table(
        name = "issue",
        schema = "github",
        indexes = @Index(name = "idx_issue_closed_by_id", columnList = "closed_by_id"),
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uq_issue",
                        columnNames = {"repository_id", "number"}))
@AssociationOverride(
        name = "closedBy",
        joinColumns = @JoinColumn(name = "closed_by_id", insertable = false, updatable = false),
        foreignKey = @ForeignKey(name = "fk_issue_closed_by"))
@AssociationOverride(
        name = "labels",
        joinTable =
                @JoinTable(
                        name = "issue_label",
                        schema = "github",
                        joinColumns = @JoinColumn(name = "issue_id"),
                        inverseJoinColumns = @JoinColumn(name = "label_id")))
@AssociationOverride(
        name = "assignees",
        joinTable =
                @JoinTable(
                        name = "issue_assignee",
                        schema = "github",
                        joinColumns = @JoinColumn(name = "issue_id"),
                        inverseJoinColumns = @JoinColumn(name = "user_id")))
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
public class Issue extends GitHubWork {

    @Enumerated(EnumType.STRING)
    @Column(length = 32)
    private Issue.@Nullable StateReason stateReason;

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
            schema = "github",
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

    @Override
    public boolean isPullRequest() {
        return false;
    }
}
