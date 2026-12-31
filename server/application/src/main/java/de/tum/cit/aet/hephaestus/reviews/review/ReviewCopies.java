package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;

/** Whose words the results behind a piece of feedback copied, as their review items record it. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@NamedInterface(name = "review", propagate = false)
public class ReviewCopies {
    private final ReviewItemRepository items;
    private final ReviewItemCustody custodies;
    private final ReviewItemCopiedIdentityRepository copies;

    /**
     * @param complete whether the review has a result, each named result is stored, and the record of each of these
     *     results names everyone
     */
    @NamedInterface(name = "review", propagate = false)
    public record Copied(boolean complete, List<PersonCopyIdentity> people) {
        public Copied {
            people = List.copyOf(people);
        }
    }

    /** The people of the results of the review and of the results in {@code resultIds}, as recorded now. */
    public Copied of(long workspaceId, UUID reviewId, Collection<UUID> resultIds) {
        var named = Set.copyOf(resultIds);
        var results = items.itemsOfResults(workspaceId, reviewId, named.toArray(UUID[]::new));
        var members = results.stream()
                .map(result -> new ReviewItem.Id(result.getReviewId(), result.getPracticeId(), result.getItemId()))
                .collect(Collectors.toSet());
        // An erasure deletes a review item before its result, so a result without a record can come from one.
        var records = custodies.custodiesOf(workspaceId, members);
        boolean complete =
                results.stream().anyMatch(result -> result.getReviewId().equals(reviewId))
                        && results.stream()
                                .map(ReviewItemRepository.ProducedResult::getResultId)
                                .collect(Collectors.toSet())
                                .containsAll(named)
                        && members.stream().allMatch(member -> {
                            var custody = records.get(member);
                            return custody != null && custody.complete();
                        });
        return new Copied(
                complete,
                records.values().stream()
                        .flatMap(custody -> custody.copiedIdentities().stream())
                        .toList());
    }

    /** Everyone whom a stored result of the workspace copied. */
    public List<PersonCopyIdentity> ofWorkspace(long workspaceId) {
        return copies.findPeopleOfResults(workspaceId);
    }
}
