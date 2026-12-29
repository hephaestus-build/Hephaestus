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
        return assignments(items.ownCopies(workspaceId, reviewId));
    }

    @Override
    public List<CopyAssignment> cited(long workspaceId, Collection<UUID> resultIds) {
        return assignments(items.citedCopies(workspaceId, resultIds));
    }

    private static List<CopyAssignment> assignments(List<ReviewItemRepository.HeldCopy> copies) {
        return copies.stream()
                .map(copy -> new CopyAssignment(copy.getJobId(), copy.getResultId()))
                .toList();
    }

    @Override
    public List<PersonCopyIdentity> peopleOfResults(long workspaceId) {
        return copiedByResults.findPeopleOfResults(workspaceId);
    }
}
