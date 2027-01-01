package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubEntity;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubWork;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.Issue;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.util.Objects;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.DynamicUpdate;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

// A flush writes only the columns this transaction changed, so an ordinary save names no key column and keeps the
// weaker row lock beside the authored-text trigger (#6208).
@DynamicUpdate
@Entity
@Table(
        name = "comment",
        schema = "github",
        indexes = {
            @Index(name = "idx_comment_issue", columnList = "issue_id,id"),
            @Index(name = "idx_comment_pull_request", columnList = "pull_request_id,id")
        },
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uq_comment_provider_native_id",
                    columnNames = {"server_id", "native_id"}),
        })
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
public class IssueComment extends GitHubEntity {

    /** GitHub's id. */
    @Column(name = "native_id", nullable = false)
    private Long nativeId;

    /**
     * Whether an erasure removed the row's authored text. Only the database writes it: it never clears, and the row
     * keeps its erased text on every later write (#6208).
     */
    @Column(name = "authored_text_erased", nullable = false, insertable = false, updatable = false)
    @ColumnDefault("false")
    @Setter(AccessLevel.NONE)
    private boolean authoredTextErased;

    @Column(columnDefinition = "TEXT")
    private @Nullable String body;

    @NonNull
    private String htmlUrl;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "author_id")
    @ToString.Exclude
    private ProviderUser author;

    /** The issue that the comment is on. Empty for a comment on a pull request. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "issue_id")
    @ToString.Exclude
    private @Nullable Issue issue;

    /** The pull request that the comment is on. Empty for a comment on an issue. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "pull_request_id")
    @ToString.Exclude
    private @Nullable PullRequest pullRequest;

    /** The issue or the pull request that the comment is on. The table lets exactly one be set. */
    public GitHubWork getWork() {
        return issue != null ? issue : Objects.requireNonNull(pullRequest);
    }

    public void setWork(GitHubWork work) {
        issue = work instanceof Issue on ? on : null;
        pullRequest = work instanceof PullRequest on ? on : null;
    }

    /** A row whose text an erasure removed takes no text, as the database keeps none (#6208). */
    public void setBody(@Nullable String body) {
        this.body = authoredTextErased ? null : body;
    }
}
