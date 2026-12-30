package de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import java.time.Instant;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

@WorkspaceAgnostic("The caller holds the shared merge request and resolves the author on its provider")
interface GitLabApprovalRepository extends Repository<PullRequestReview, Long> {

    /** Another merge request can claim the same key concurrently, even while we hold this one's row lock. */
    @NativeQuery("""
            INSERT INTO pull_request_review
                (provider_id, native_id, pull_request_id, author_id, html_url, state, is_dismissed, submitted_at)
            VALUES (:providerId, :nativeId, :pullRequestId, :authorId, :url, 'APPROVED', false, :submittedAt)
            ON CONFLICT (provider_id, native_id) DO NOTHING
            RETURNING *
            """)
    Optional<PullRequestReview> insertApproval(
            @Param("providerId") long providerId,
            @Param("nativeId") long nativeId,
            @Param("pullRequestId") long pullRequestId,
            @Param("authorId") long authorId,
            @Param("url") String url,
            @Param("submittedAt") @Nullable Instant submittedAt);
}
