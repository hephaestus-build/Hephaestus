package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.spi.PrivateReviewRequesters;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceMemberships;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class PrivateReviewRequesterService implements PrivateReviewRequesters {
    private final ReviewRepository reviews;
    private final WorkspaceMemberships members;
    private final AccountDirectory accounts;

    // The model proxy asks before every call of every review, so a review that is not private costs one read.
    @Override
    @Transactional(readOnly = true)
    public Optional<Requester> requesterOf(long workspaceId, UUID reviewId) {
        return reviews.findPrivateRequest(workspaceId, reviewId).map(request -> {
            var accountId = request.getRequestedById();
            return new Requester(accountId, accountId != null && isCurrent(workspaceId, accountId));
        });
    }

    @Override
    @Transactional(readOnly = true)
    @WorkspaceAgnostic("A person's export and erasure span workspaces")
    public List<UUID> reviewsOf(long accountId) {
        return reviews.findPrivateIdsOf(accountId);
    }

    private boolean isCurrent(long workspaceId, long accountId) {
        return accounts.find(accountId)
                        .filter(AccountDirectory.AccountView::active)
                        .isPresent()
                && members.activeRole(workspaceId, accountId).isPresent();
    }
}
