package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class CopyAssignmentsService implements CopyAssignments {
    private final ReviewItemRepository items;
    private final ReviewItemCopiedIdentityRepository copiedByResults;

    @Override
    public List<CopyAssignment> own(long workspaceId, UUID reviewId) {
        return items.ownCopies(workspaceId, reviewId);
    }

    @Override
    public List<CopyAssignment> cited(long workspaceId, Collection<UUID> resultIds) {
        return items.citedCopies(workspaceId, resultIds);
    }

    @Override
    public List<PersonCopyIdentity> peopleOfResults(long workspaceId) {
        return copiedByResults.findPeopleOfResults(workspaceId);
    }
}
