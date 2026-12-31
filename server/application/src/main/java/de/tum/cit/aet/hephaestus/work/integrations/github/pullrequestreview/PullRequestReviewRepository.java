package de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreview;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.RepositoryItemCountProjection;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

/**
 * Holds domain-agnostic queries for the work.scm domain. Scope-filtered queries (those that join
 * with host-application entities) belong in the host application to keep architecture boundaries clean.
 *
 * <p>Workspace-agnostic by design: reviews are scoped through
 * {@code pull_request_id -> pull_request.repository_id -> repository.workspace_id}.
 * Provider-domain lookups (by native ID + provider ID, by pull-request ID) run during
 * sync flows; workspace context is established by the caller.
 */
@Repository
@WorkspaceAgnostic("SCM mirror rows are shared across workspaces; callers validate the provider or monitored scope")
public interface PullRequestReviewRepository extends JpaRepository<PullRequestReview, Long> {
    /** Every workspace's reviews. Only tests call it, to check what sync stored; production code reads by scope. */
    @Override
    @WorkspaceAgnostic("Reads every workspace's mirror rows; only tests call it, to check what sync stored")
    List<PullRequestReview> findAll();

    Optional<PullRequestReview> findByNativeIdAndProviderId(Long nativeId, Long providerId);

    @Query("""
        SELECT prr FROM PullRequestReview prr
        LEFT JOIN FETCH prr.pullRequest p LEFT JOIN FETCH p.author
        WHERE prr.id IN :ids
        """)
    List<PullRequestReview> findAllByIdWithPullRequestAuthor(@Param("ids") Collection<Long> ids);

    /**
     * Per-repository review count for the sync-observability breakdown, batched over every repository of
     * a connection in one grouped join. Reviews arrive nested inside the pull-request backfill's GraphQL
     * pages, so this count stalling while the pull-request count keeps rising is a real and otherwise
     * silent failure — which is the reason this class gets its own row.
     *
     * <p>Reviews of a tombstoned pull request are excluded, matching how the pull-request count itself
     * already drops tombstoned rows. A review has no tombstone of its own; the parent's is the only
     * signal, and counting orphans of a deleted PR would leave this row permanently inflated. The
     * predicate rides the {@code r.pullRequest} join the grouping already needs.
     */
    @WorkspaceAgnostic(
            "Counts the shared mirror rows of repositories that the caller resolved through the workspace's monitors")
    @Query("SELECT r.pullRequest.repository.id AS repositoryId, COUNT(r) AS itemCount FROM PullRequestReview r "
            + "WHERE r.pullRequest.repository.id IN :repositoryIds AND r.pullRequest.deletedAt IS NULL "
            + "GROUP BY r.pullRequest.repository.id")
    List<RepositoryItemCountProjection> countGroupedByRepositoryIds(
            @Param("repositoryIds") Collection<Long> repositoryIds);

    @Query("""
        SELECT prr FROM PullRequestReview prr LEFT JOIN FETCH prr.author
        WHERE prr.pullRequest.id = :pullRequestId AND prr.state NOT IN :excludedStates
        ORDER BY CASE WHEN
            :gitLab = true
            AND prr.state = de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreview.PullRequestReview$State.APPROVED
            AND prr.isDismissed = false
            THEN 0 ELSE 1 END,
            prr.submittedAt DESC NULLS LAST, prr.id DESC
        """)
    List<PullRequestReview> findRecentByPullRequestIdWithAuthor(
            @Param("pullRequestId") Long pullRequestId,
            @Param("gitLab") boolean gitLab,
            @Param("excludedStates") Collection<PullRequestReview.State> excludedStates,
            Pageable pageable);

    /**
     * Which of {@code ids} have no author and one of {@code providers}. Keyed by the ids, with no join, so the tenancy
     * inspector reads it as a keyed load of mirror rows ({@link ErasedGitLabReviews}).
     */
    @Query("""
        SELECT prr.id FROM PullRequestReview prr
        WHERE prr.id IN :ids AND prr.author IS NULL AND prr.providerId IN :providers
        """)
    List<Long> findAuthorlessIds(@Param("ids") Collection<Long> ids, @Param("providers") Collection<Long> providers);

    /**
     * Deletes the COMMENTED review {@code id} when no comment names it any more. It flushes first, so a comment that
     * this transaction moved to another review counts as moved. A bulk delete, as removing the entity would also
     * remove the comments that its loaded collection still holds.
     */
    @WorkspaceAgnostic(
            "Deletes one shared mirror row by its ID, which the caller read from a comment it locked, once no comment names it")
    @Modifying(flushAutomatically = true)
    @Query("""
        DELETE FROM PullRequestReview prr
        WHERE prr.id = :id AND prr.state = de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreview.PullRequestReview.State.COMMENTED
          AND NOT EXISTS (SELECT c.id FROM PullRequestReviewComment c WHERE c.review = prr)
        """)
    int deleteEmptyCommented(@Param("id") long id);
}
