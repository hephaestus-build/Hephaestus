package de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreview;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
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
        LEFT JOIN FETCH prr.author JOIN FETCH prr.pullRequest p LEFT JOIN FETCH p.author
        WHERE prr.id IN :ids
        """)
    List<PullRequestReview> findAllByIdWithPeople(@Param("ids") Collection<Long> ids);

    /** The submitted reviews with their author, newest first. */
    @WorkspaceAgnostic("Reads the stored rows of an indexed item; its repository is authorized before use")
    @Query("""
        SELECT prr FROM PullRequestReview prr
        LEFT JOIN FETCH prr.author JOIN FETCH prr.pullRequest p LEFT JOIN FETCH p.author
        WHERE prr.pullRequest.id = :pullRequestId
            AND prr.state <> de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreview.PullRequestReview$State.PENDING
        ORDER BY prr.submittedAt DESC NULLS FIRST, prr.id DESC
        """)
    @WorkspaceAgnostic("Reads the shared mirror rows of one pull request that the caller resolved in its workspace")
    List<PullRequestReview> findSubmittedByPullRequestId(@Param("pullRequestId") long pullRequestId);
}
