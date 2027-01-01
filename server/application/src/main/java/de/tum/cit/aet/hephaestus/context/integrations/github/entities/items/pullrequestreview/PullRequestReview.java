package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubEntity;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewcomment.PullRequestReviewComment;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.HashSet;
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

// A flush writes only the columns this transaction changed: a sync that loaded the review before an erasure rewrote
// native_id, author_id and body cannot write the old values back (#6209).
@DynamicUpdate
@Entity
@Table(
        name = "review",
        schema = "github",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uq_pr_review_provider_native_id",
                    columnNames = {"server_id", "native_id"}),
        })
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
public class PullRequestReview extends GitHubEntity {

    /** GitHub's id. */
    @Column(name = "native_id", nullable = false)
    private Long nativeId;

    /** HQL: the review {@code review} is a verdict that still stands: an approval or a request for changes. */
    public static final String VERDICT = """
            review.isDismissed = false
            AND review.state IN (
                de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.PullRequestReview$State.APPROVED,
                de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.PullRequestReview$State.CHANGES_REQUESTED
            )
            """;

    /** HQL: the review {@code review} still stands: submitted with a verdict or a comment, and not dismissed. */
    public static final String STANDING = """
            review.isDismissed = false
            AND review.state IN (
                de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.PullRequestReview$State.APPROVED,
                de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.PullRequestReview$State.CHANGES_REQUESTED,
                de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.PullRequestReview$State.COMMENTED
            )
            """;

    @Column(columnDefinition = "TEXT")
    private @Nullable String body;

    /**
     * Whether an erasure removed the row's authored text. Only the database writes it: it never clears, and the row
     * keeps its erased text on every later write (#6208).
     */
    @Column(name = "authored_text_erased", nullable = false, insertable = false, updatable = false)
    @ColumnDefault("false")
    @Setter(AccessLevel.NONE)
    private boolean authoredTextErased;

    // We handle dismissed in a separate field to keep the original state
    @NonNull
    @Enumerated(EnumType.STRING)
    private State state;

    private boolean isDismissed;

    @NonNull
    private String htmlUrl;

    private @Nullable Instant submittedAt;

    private @Nullable String commitId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "author_id")
    @ToString.Exclude
    private @Nullable ProviderUser author;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "pull_request_id")
    @ToString.Exclude
    @Nullable
    private PullRequest pullRequest;

    @OneToMany(mappedBy = "review", cascade = CascadeType.REMOVE, orphanRemoval = true)
    @ToString.Exclude
    private Set<PullRequestReviewComment> comments = new HashSet<>();

    /**
     * Adds a comment to this review and maintains bidirectional consistency.
     *
     * @param comment the comment to add
     */
    public void addComment(PullRequestReviewComment comment) {
        if (comment != null) {
            this.comments.add(comment);
            comment.setReview(this);
        }
    }

    /**
     * Removes a comment from this review and maintains bidirectional consistency.
     * <p>
     * CRITICAL: This method must be called BEFORE deleting the comment entity
     * when orphanRemoval=true to avoid TransientObjectException.
     *
     * @param comment the comment to remove
     */
    public void removeComment(PullRequestReviewComment comment) {
        if (comment != null) {
            this.comments.remove(comment);
            comment.setReview(null);
        }
    }

    /** A row whose text an erasure removed takes no text, as the database keeps none (#6208). */
    public void setBody(@Nullable String body) {
        this.body = authoredTextErased ? null : body;
    }

    /**
     * Review state. Maps directly to GitHub GraphQL PullRequestReviewState enum.
     * <p>
     * Note: The {@code isDismissed} field provides additional context for dismissed
     * reviews while preserving the original review state (e.g., an APPROVED review
     * that was later dismissed).
     *
     * @see <a href="https://docs.github.com/en/graphql/reference/enums#pullrequestreviewstate">GitHub PullRequestReviewState</a>
     */
    public enum State {
        /** Review with comments only, no approval/rejection. */
        COMMENTED,
        /** Review approving the changes. */
        APPROVED,
        /** Review requesting changes before merge. */
        CHANGES_REQUESTED,
        /** Review is pending and not yet submitted (only visible to the author). */
        PENDING,
        /** Review was dismissed by a maintainer. */
        DISMISSED,
        /** Unknown or unmapped state (fallback for forward compatibility). */
        UNKNOWN,
    }
}
