package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest;

import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.CheckState;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.HeadCheckRuns;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.ReviewDecision;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubWork;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.Issue;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewcomment.PullRequestReviewComment;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewthread.PullRequestReviewThread;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.Team;
import jakarta.persistence.AssociationOverride;
import jakarta.persistence.CascadeType;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;
import org.hibernate.annotations.BatchSize;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.DynamicUpdate;
import org.jspecify.annotations.Nullable;

/**
 * A pull request of GitHub, stored in {@code github.pull_request}.
 * <p>
 * <b>PR-specific Relationships:</b>
 * <ul>
 *   <li>{@link #mergedBy} – User who merged the PR (null if open/closed without merge)</li>
 *   <li>{@link #requestedReviewers} – Users the provider lists as reviewers, with GitLab's review state</li>
 *   <li>{@link #requestedTeams} – GitHub teams requested to review</li>
 *   <li>{@link #reviews} – Actual code review submissions</li>
 *   <li>{@link #reviewComments} – Line-level comments on the diff</li>
 *   <li>{@link #reviewThreads} – Threaded conversations on specific code ranges</li>
 * </ul>
 * <p>
 * <b>Branch Information:</b>
 * <ul>
 *   <li>{@link #headRefName}/{@link #headRefOid} – Source branch name and commit SHA</li>
 *   <li>{@link #baseRefName}/{@link #baseRefOid} – Target branch name and commit SHA</li>
 * </ul>
 *
 * @see Issue
 * @see PullRequestReview
 */
@Entity
// An UPDATE names only the changed columns. Thus it names no unchanged key column, so the link trigger's BEFORE UPDATE
// takes no FOR UPDATE lock that blocks foreign-key writes to this row (database-migration.mdx). A save also never
// writes back a link that the erasure cleared after this row was read (#6188).
@DynamicUpdate
@Table(
        name = "pull_request",
        schema = "github",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uq_pull_request",
                        columnNames = {"repository_id", "number"}))
@AssociationOverride(
        name = "closedBy",
        joinColumns = @JoinColumn(name = "closed_by_id", insertable = false, updatable = false),
        foreignKey = @ForeignKey(name = "fk_pull_request_closed_by"))
@AssociationOverride(
        name = "labels",
        joinTable =
                @JoinTable(
                        name = "pull_request_label",
                        schema = "github",
                        joinColumns = @JoinColumn(name = "pull_request_id"),
                        inverseJoinColumns = @JoinColumn(name = "label_id")))
@AssociationOverride(
        name = "assignees",
        joinTable =
                @JoinTable(
                        name = "pull_request_assignee",
                        schema = "github",
                        joinColumns = @JoinColumn(name = "pull_request_id"),
                        inverseJoinColumns = @JoinColumn(name = "user_id")))
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
public class PullRequest extends GitHubWork {

    @Override
    public Map<String, String> reviewState() {
        var facts = new HashMap<>(super.reviewState());
        if (draft != null) facts.put("draftStatus", draft ? "DRAFT" : "NOT_DRAFT");
        return Map.copyOf(facts);
    }

    private @Nullable Instant mergedAt;

    private @Nullable Boolean draft;

    @Column(name = "merged")
    private boolean isMerged;

    @ColumnDefault("0")
    private int commits;

    @ColumnDefault("0")
    private int additions;

    @ColumnDefault("0")
    private int deletions;

    @ColumnDefault("0")
    private int changedFiles;

    /**
     * When every count was last read from the provider at once. Null until then, and again after an event moved the
     * head or the target without the counts of the new diff.
     */
    @Column(name = "read_whole_at")
    private @Nullable Instant readWholeAt;

    /** The start of the latest complete read of review decisions, independent of comments and requested reviewers. */
    @Setter(AccessLevel.NONE)
    @Column(name = "reviews_read_whole_at", insertable = false, updatable = false)
    private @Nullable Instant reviewsReadWholeAt;

    /**
     * The head whose whole commit list was read from GitHub, stored and linked. All commits of the pull request are
     * known while this is {@link #headRefOid}, so a push makes them unknown. The list holds what the target does not, so
     * another target empties this. Null until such a read.
     */
    @Column(name = "commits_read_head", length = 40)
    private @Nullable String commitsReadHead;

    /** The head for which GitHub counts more commits than it lists. It is not asked again for that head and target. */
    @Column(name = "commits_unlisted_head", length = 40)
    private @Nullable String commitsUnlistedHead;

    /**
     * The review decision state of the pull request.
     * Indicates whether the PR has been approved, changes requested, or review required.
     * Only the GraphQL sync states one; null where it has not, or, on GitLab, where it did not read every reviewer
     * and approver or a webhook has since changed someone's review (docs/contributor/sync-lifecycle.mdx).
     */
    @Nullable
    @Enumerated(EnumType.STRING)
    private ReviewDecision reviewDecision;

    /**
     * The merge state status of the pull request.
     * Indicates whether the PR can be merged based on branch status and CI checks.
     * Only available via GraphQL sync; null for webhook-only updates.
     */
    @Nullable
    @Enumerated(EnumType.STRING)
    private MergeStateStatus mergeStateStatus;

    /**
     * Whether the pull request can be merged based on conflict status.
     * True = mergeable, False = conflicting, null = unknown/calculating.
     */
    @Nullable
    private Boolean mergeable;

    /**
     * The name of the source branch (e.g., "feature/my-feature").
     */
    private @Nullable String headRefName;

    /**
     * The name of the target branch (e.g., "main").
     */
    private @Nullable String baseRefName;

    /**
     * The SHA of the head commit (40 characters).
     */
    @Column(name = "head_sha", length = 40)
    private @Nullable String headRefOid;

    /**
     * The SHA of the base commit (40 characters).
     */
    @Column(name = "base_sha", length = 40)
    private @Nullable String baseRefOid;

    /**
     * The SHA of the merge commit produced when this pull request was merged.
     * <p>
     * For GitLab merge requests, populated from GraphQL {@code MergeRequest.mergeCommitSha}.
     * This is the anchor used by the commit→MR linker fallback when
     * {@code commitsWithoutMergeCommits} harvest does not cover historical MRs.
     * GitHub can supply a test merge before the pull request merges. Only a merged pull request
     * can supply its resulting commit here.
     */
    @Nullable
    @Column(name = "merge_commit_sha", length = 40)
    private String mergeCommitSha;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "merged_by_id")
    @ToString.Exclude
    private ProviderUser mergedBy;

    @OneToMany(mappedBy = "pullRequest", cascade = CascadeType.ALL, orphanRemoval = true)
    @BatchSize(size = 50)
    @ToString.Exclude
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private Set<RequestedReviewer> requestedReviewers = new HashSet<>();

    /**
     * When Hephaestus received what is stored about the reviews: the {@link #requestedReviewers} and
     * {@link #requestedTeams}, and on GitLab the approvals and review decision ({@link #takesReviewSnapshotAt}); null
     * until one was stored.
     */
    @Nullable
    @Column(name = "reviewers_observed_at")
    private Instant reviewersObservedAt;

    /** Teams asked to review; GitHub only. */
    @OneToMany(mappedBy = "pullRequest", cascade = CascadeType.ALL, orphanRemoval = true)
    @BatchSize(size = 50)
    @ToString.Exclude
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private Set<RequestedTeam> requestedTeams = new HashSet<>();

    /**
     * What the provider's checks said about the head, and for which head. Null until a sync or a
     * check event observed one; {@link #headCheckSha} names the commit the state belongs to, so a
     * state observed for an earlier head is not read as the current one.
     */
    @Nullable
    @Enumerated(EnumType.STRING)
    @Column(name = "checks_state", length = 16)
    private CheckState headCheckState;

    @Nullable
    @Column(name = "checks_sha", length = 40)
    private String headCheckSha;

    /**
     * When the provider was asked for, or sent, the stored {@link #headCheckState}: a sync or read by when it asked,
     * a check webhook by when Hephaestus received it. Null where the observation was not dated, as on GitHub and in
     * records stored before, so its age is unknown.
     */
    @Nullable
    @Column(name = "checks_observed_at")
    private Instant headCheckObservedAt;

    /**
     * The commit of {@link #rollupContexts}. It can differ from {@link #headCheckSha}, because not every check event
     * lists the runs. Null until a read listed them, as are the three fields below.
     */
    @Nullable
    @Column(name = "rollup_sha", length = 40)
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private String rollupSha;

    @Nullable
    @Column(name = "rollup_complete")
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private Boolean rollupComplete;

    @Nullable
    @Column(name = "rollup_observed_at")
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private Instant rollupObservedAt;

    @Nullable
    @Column(name = "rollup_awaiting_approval")
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private Boolean rollupAwaitingApproval;

    /** The single runs behind {@link #headCheckState}, as the last read that listed them showed them. */
    @ElementCollection
    @CollectionTable(
            schema = "github",
            name = "status_check_rollup_context",
            joinColumns = @JoinColumn(name = "pull_request_id"),
            foreignKey = @ForeignKey(name = "fk_status_check_rollup_context_pull_request"))
    @OrderColumn(name = "position")
    @BatchSize(size = 50)
    @ToString.Exclude
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private List<StatusCheckRollupContext> rollupContexts = new ArrayList<>();

    @OneToMany(mappedBy = "pullRequest", cascade = CascadeType.REMOVE, orphanRemoval = true)
    @BatchSize(size = 50)
    @ToString.Exclude
    private Set<PullRequestReview> reviews = new HashSet<>();

    @OneToMany(mappedBy = "pullRequest", cascade = CascadeType.REMOVE, orphanRemoval = true)
    @ToString.Exclude
    private Set<PullRequestReviewComment> reviewComments = new HashSet<>();

    @OneToMany(mappedBy = "pullRequest", cascade = CascadeType.REMOVE, orphanRemoval = true)
    @ToString.Exclude
    private Set<PullRequestReviewThread> reviewThreads = new HashSet<>();

    /** Whether the work is merged. The provider dates only a merge, so a merge time is one also without the flag. */
    public boolean isMerged() {
        return isMerged || mergedAt != null;
    }

    /**
     * Whether {@link #isMerged} is an answer. A GitHub comment can store a closed pull request. Its payload has
     * no head, and Hephaestus does not read a merge from it. Every payload that names a head also tells whether the work
     * is merged.
     */
    public boolean mergeKnown() {
        return isMerged() || getState() == State.OPEN || headRefOid != null;
    }

    /**
     * Whether the commits, additions, deletions and changed files are the provider's. If not, they are zero, and no
     * reader may state them. A row from before {@link #readWholeAt} existed has none, and its commits decide.
     */
    public boolean countsKnown() {
        return readWholeAt != null || commits > 0;
    }

    @Override
    public boolean isPullRequest() {
        return true;
    }

    /**
     * Adds a review to this pull request and maintains bidirectional consistency.
     *
     * @param review the review to add
     */
    public void addReview(PullRequestReview review) {
        if (review != null) {
            this.reviews.add(review);
            review.setPullRequest(this);
        }
    }

    /**
     * Removes a review from this pull request and maintains bidirectional consistency.
     *
     * @param review the review to remove
     */
    public void removeReview(PullRequestReview review) {
        if (review != null) {
            this.reviews.remove(review);
            review.setPullRequest(null);
        }
    }

    /** The requested reviewers, read-only: {@link #replaceRequestedReviewers} is the one way to change them. */
    public Set<RequestedReviewer> getRequestedReviewers() {
        return Collections.unmodifiableSet(requestedReviewers);
    }

    /** The requested teams, read-only: {@link #replaceRequestedTeams} is the one way to change them. */
    public Set<RequestedTeam> getRequestedTeams() {
        return Collections.unmodifiableSet(requestedTeams);
    }

    /**
     * Replaces the requested reviewers with the provider's list, received at {@code observedAt}, each with the state
     * the provider gives them. A reviewer already listed keeps their row, so a state change is an update, not a new
     * row.
     *
     * <p>The review requests, people and teams, are a dated snapshot: a list received before the stored one changes
     * nothing, so a late or backlogged payload cannot remove, re-add or restate a request, and a list received at the
     * same instant applies, so a redelivery restates what it said. Instants compare to the microsecond PostgreSQL
     * stores, so a stored one compares the same before and after it is read back. A writer that races another reads
     * the pull request through {@link PullRequestRepository#findForUpdateByRepositoryIdAndNumber} first.
     *
     * @return whether anything changed
     */
    public boolean replaceRequestedReviewers(Set<ProviderUser> reviewers, Instant observedAt) {
        if (!takesReviewSnapshotAt(observedAt)) {
            return false;
        }
        Set<Long> wanted = reviewers.stream().map(ProviderUser::getId).collect(Collectors.toSet());
        boolean changed = requestedReviewers.removeIf(
                listed -> !wanted.contains(listed.getUser().getId()));
        Set<Long> listed = requestedReviewers.stream()
                .map(reviewer -> reviewer.getUser().getId())
                .collect(Collectors.toSet());
        for (ProviderUser reviewer : reviewers) {
            if (listed.add(reviewer.getId())) {
                requestedReviewers.add(new RequestedReviewer(this, reviewer));
                changed = true;
            }
        }
        return changed;
    }

    /**
     * Replaces the requested teams with the provider's list, received at {@code observedAt} and dated as
     * {@link #replaceRequestedReviewers} describes.
     *
     * @return whether the set changed
     */
    public boolean replaceRequestedTeams(Set<Team> teams, Instant observedAt) {
        if (!takesReviewSnapshotAt(observedAt)) {
            return false;
        }
        Set<Long> wanted = teams.stream().map(Team::getId).collect(Collectors.toSet());
        boolean changed = requestedTeams.removeIf(
                request -> !wanted.contains(request.getTeam().getId()));
        Set<Long> listed = requestedTeams.stream()
                .map(request -> request.getTeam().getId())
                .collect(Collectors.toSet());
        for (Team team : teams) {
            if (!listed.contains(team.getId())) {
                requestedTeams.add(new RequestedTeam(this, team));
                changed = true;
            }
        }
        return changed;
    }

    /**
     * Whether what Hephaestus received at {@code observedAt} about the reviews — the review requests, one person's
     * approval act, or a read of the approvers and the review decision — is not older than what is stored; if so,
     * dates the stored reviews by it. An approval hook processed after a later read of the same reviews then changes
     * nothing, and neither does a read begun before a later hook.
     */
    public boolean takesReviewSnapshotAt(Instant observedAt) {
        Instant stored = observedAt.truncatedTo(ChronoUnit.MICROS);
        if (reviewersObservedAt != null && stored.isBefore(reviewersObservedAt)) {
            return false;
        }
        reviewersObservedAt = stored;
        return true;
    }

    /**
     * A provider rollup replaces the state of the head. A single suite or status can only worsen it.
     * A first success stays pending until the rollup confirms that all checks passed.
     * A change without a date makes the stored observation's age unknown.
     *
     * @return whether the observation changed anything
     */
    public boolean observeHeadChecks(String sha, CheckState state, boolean rollup) {
        boolean changed = recordHeadChecks(sha, state, rollup);
        if (changed) {
            this.headCheckObservedAt = null;
        }
        return changed;
    }

    /**
     * Records what the checks said about {@code sha}, as {@link #observeHeadChecks(String, CheckState, boolean)}
     * does, including the need for a rollup to confirm success. The provider was asked or sent it at
     * {@code observedAt}. An observation older than the stored one
     * changes nothing, whichever commit either is about: a read begun before a pipeline finished, or a delayed
     * pipeline hook, would otherwise put back a state the provider has since replaced. One at the same instant, to the
     * microsecond PostgreSQL stores, applies, so a redelivery restates it. A stored observation of unknown age takes
     * any dated one. A writer reads the pull request through
     * {@link PullRequestRepository#findForUpdateByRepositoryIdAndNumber} first, so two writers compare in turn.
     *
     * @return whether the observation changed anything
     */
    public boolean observeHeadChecks(String sha, CheckState state, boolean rollup, Instant observedAt) {
        Instant stored = observedAt.truncatedTo(ChronoUnit.MICROS);
        if (headCheckObservedAt != null && stored.isBefore(headCheckObservedAt)) {
            return false;
        }
        boolean changed = recordHeadChecks(sha, state, rollup) || !stored.equals(headCheckObservedAt);
        this.headCheckObservedAt = stored;
        return changed;
    }

    /**
     * Stores the runs one read listed. A read of the same commit that is older than the stored one changes nothing,
     * and neither does one that shows the same runs, so a redelivered hook or a repeated read keeps the stored time.
     * The work of an erased author takes no runs.
     *
     * @return whether the stored runs changed
     */
    public boolean observeHeadCheckRuns(HeadCheckRuns observed) {
        if (isAuthoredTextErased()) return false;
        Instant observedAt = observed.observedAt().truncatedTo(ChronoUnit.MICROS);
        HeadCheckRuns stored = getHeadCheckRuns();
        if (stored != null
                && stored.sha().equals(observed.sha())
                && (observedAt.isBefore(stored.observedAt()) || observed.sameRunsAs(stored))) {
            return false;
        }
        this.rollupSha = observed.sha();
        this.rollupComplete = observed.complete();
        this.rollupObservedAt = observedAt;
        this.rollupAwaitingApproval = HeadCheckRuns.AWAITING_APPROVAL.equals(observed.limitation());
        this.rollupContexts.clear();
        observed.runs().stream().map(StatusCheckRollupContext::of).forEach(rollupContexts::add);
        return true;
    }

    /**
     * The single runs of a commit, which can be an earlier one than the head. Null until a read listed them. Only for a
     * writer that holds the lock of this row: the list comes from a second statement, and a sync can replace it before.
     * A reader asks {@link PullRequestRepository#findHeadCheckRuns(long)}.
     */
    @Nullable
    HeadCheckRuns getHeadCheckRuns() {
        if (rollupSha == null) return null;
        return headCheckRuns(
                rollupSha,
                Boolean.TRUE.equals(rollupComplete),
                Objects.requireNonNull(rollupObservedAt),
                Boolean.TRUE.equals(rollupAwaitingApproval),
                rollupContexts);
    }

    static HeadCheckRuns headCheckRuns(
            String sha,
            boolean complete,
            Instant observedAt,
            boolean awaitingApproval,
            List<StatusCheckRollupContext> contexts) {
        return new HeadCheckRuns(
                sha,
                contexts.stream().map(StatusCheckRollupContext::run).toList(),
                complete,
                observedAt,
                awaitingApproval ? HeadCheckRuns.AWAITING_APPROVAL : null);
    }

    /**
     * What the checks said about {@link #headCheckSha}. A head whose CI waits for a maintainer's approval has not run
     * it, so it is pending even when GitHub's rollup reads success: the rollup leaves such a suite out.
     */
    public @Nullable CheckState getHeadCheckState() {
        return headCheckState != null
                        && Boolean.TRUE.equals(rollupAwaitingApproval)
                        && Objects.equals(rollupSha, headCheckSha)
                ? HeadCheckRuns.awaitingApproval(headCheckState)
                : headCheckState;
    }

    private boolean recordHeadChecks(String sha, CheckState state, boolean rollup) {
        CheckState next = state;
        if (!rollup) {
            CheckState previous = sha.equals(headCheckSha) ? headCheckState : null;
            if (previous != null) next = worse(previous, state);
            if (next == CheckState.SUCCESS && previous != CheckState.SUCCESS) next = CheckState.PENDING;
        }
        if (sha.equals(this.headCheckSha) && next == this.headCheckState) {
            return false;
        }
        this.headCheckSha = sha;
        this.headCheckState = next;
        return true;
    }

    private static CheckState worse(CheckState recorded, CheckState observed) {
        return rank(observed) > rank(recorded) ? observed : recorded;
    }

    /** FAILURE outranks CANCELLED outranks PENDING outranks SUCCESS outranks an absent or skipped check. */
    private static int rank(CheckState state) {
        return switch (state) {
            case NONE, NO_PIPELINE, SKIPPED -> 0;
            case SUCCESS -> 1;
            case PENDING -> 2;
            case CANCELLED -> 3;
            case FAILURE -> 4;
        };
    }

    /*
     * Other fields intentionally not synced:
     * - MergeQueueEntry.position / MergeQueueEntry.estimatedTimeToMerge (GraphQL only)
     */
}
