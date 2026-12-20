package de.tum.cit.aet.hephaestus.reviews.practices.result;

import de.tum.cit.aet.hephaestus.agentruns.practices.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.agentruns.practices.spi.HistoryCustodyQuery;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.practices.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.TeamAiReviewCheck;
import de.tum.cit.aet.hephaestus.workspaces.spi.MembershipReviewSelection;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ResultAdmissionPolicy {
    private final WorkspaceQueries workspaces;
    private final MembershipReviewSelection selections;
    private final HistoryCustodyQuery custody;
    private final TeamAiReviewCheck teamAi;

    /**
     * What staging and every seal may admit for the review's job now. A review that the team AI rule keeps from every
     * model admits nothing; a rule that cannot be read throws, so the caller's transaction admits and withholds nothing.
     */
    public Assessment assess(long workspaceId, Review review, UUID jobId) {
        boolean teamRefused = !teamAi.permits(workspaceId, review.getId());
        var workspace = workspaces.findById(workspaceId).orElseThrow();
        String scopeReason = !workspace.active()
                ? ReviewWithholdings.WORKSPACE_INACTIVE
                : workspace.reviewSettings().rolloutRevision() != review.getRolloutRevision()
                        ? ReviewWithholdings.STALE_ROLLOUT_REVISION
                        : null;
        var authority = custody.find(workspaceId, List.of(jobId));
        return new Assessment(
                teamRefused,
                authority,
                !authority.complete() || !authority.sourceJobIds().contains(jobId),
                scopeReason,
                selections.eligibleAccountIds(workspaceId));
    }

    public record Assessment(
            boolean teamRefused,
            HistoryCustody copyAuthority,
            boolean authorityUnavailable,
            @Nullable String scopeReason,
            Set<Long> eligible) {
        /** Why the member must be withheld; the team AI rule names a review that no model may read before all else. */
        public @Nullable String reason(@Nullable Long developerId) {
            if (teamRefused) return ReviewStopReason.TEAM_AI_NOT_PERMITTED.name();
            return authorityUnavailable
                    ? ReviewWithholdings.COPY_AUTHORITY_UNAVAILABLE
                    : scopeReason != null
                            ? scopeReason
                            : developerId != null && !eligible.contains(developerId)
                                    ? ReviewWithholdings.ROLE_UNAVAILABLE
                                    : null;
        }
    }
}
