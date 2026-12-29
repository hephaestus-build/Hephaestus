package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
final class ReviewsDataOwner implements DataOwner {
    private final OwnedStores local;
    private final ObjectMapper mapper;
    private final EvidenceFolderPersonDataCatalog evidence;
    private final BoardReviewExportAdapter reviews;

    ReviewsDataOwner(
            ObjectMapper mapper,
            EvidenceFolderPersonDataCatalog evidence,
            ReviewPeoplePersonDataCatalog people,
            ReviewOccasionPersonDataCatalog occasions,
            BoardReviewExportAdapter reviews) {
        local = OwnedStores.of(evidence, people, occasions);
        this.mapper = mapper;
        this.evidence = evidence;
        this.reviews = reviews;
    }

    @Override
    public Map<String, Policy> stores() {
        return local.policies();
    }

    @Override
    public Found find(Search search) {
        if (!(search instanceof Sources(var person))) return local.find(search);
        return new Person(person.withEvidence(
                union(person.derivedJobIds(), evidence.jobsContaining(person)),
                union(person.derivedResultIds(), evidence.resultsWithoutMakers(person))));
    }

    private static List<UUID> union(List<UUID> known, Set<UUID> found) {
        return Stream.concat(known.stream(), found.stream()).distinct().sorted().toList();
    }

    @Override
    public Result erase(Removal removal) {
        return local.erase(removal);
    }

    @Override
    public Owner owner() {
        return Owner.REVIEWS;
    }

    @Override
    public List<Section> export(ExportRequest request) {
        if (!(request instanceof Current current)) return local.records((Frozen) request);
        return List.of(
                new Section(
                        PortableField.BOARD_REVIEW_OBSERVATIONS,
                        mapper.valueToTree(reviews.observations(current.accountId()))),
                new Section(
                        PortableField.FEEDBACK_CALLS,
                        mapper.valueToTree(evidence.ownFeedbackCalls(current.accountId()))));
    }
}
