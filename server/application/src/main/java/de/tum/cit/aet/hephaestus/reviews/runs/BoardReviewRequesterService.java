package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.accounts.account.people.People;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceMemberships;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.requests.spi.BoardReviewRequesters;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
class BoardReviewRequesterService implements BoardReviewRequesters {
    private final ReviewRepository reviews;
    private final WorkspaceMemberships members;
    private final People accounts;
    private final ActorPlaces places;

    // The model proxy asks before every call of every review, so a review of no board costs one read.
    @Override
    @Transactional(readOnly = true)
    public Optional<Requester> requesterOf(long workspaceId, UUID reviewId) {
        return reviews.findBoardRequest(workspaceId, reviewId).map(request -> {
            var accountId = request.getRequestedById();
            return new Requester(accountId, accountId != null && isCurrent(workspaceId, accountId));
        });
    }

    @Override
    @Transactional(readOnly = true)
    public List<UUID> ofBoard(long workspaceId, long itemId) {
        return reviews.findOfBoard(workspaceId, itemId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<UUID> reviewsOf(long accountId) {
        // The caller can have pending writes that need its own binding. Each visit only reads IDs.
        reviews.flush();
        var ids = new ArrayList<UUID>();
        places.inOwnWorkspaces(workspace -> ids.addAll(reviews.findBoardReviewsOf(workspace, accountId)));
        return List.copyOf(ids);
    }

    private boolean isCurrent(long workspaceId, long accountId) {
        return accounts.find(accountId).filter(People.AccountView::active).isPresent()
                && members.activeRole(workspaceId, accountId).isPresent();
    }
}
