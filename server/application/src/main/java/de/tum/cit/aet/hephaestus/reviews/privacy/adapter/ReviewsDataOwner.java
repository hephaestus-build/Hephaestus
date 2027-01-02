package de.tum.cit.aet.hephaestus.reviews.privacy.adapter;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataRows;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.privacy.spi.ReviewStores;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.UnattributedChecks;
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
    private final UnattributedChecks unattributed;
    private final BoardReviewExportAdapter reviews;

    ReviewsDataOwner(
            PersonDataRows operations,
            ObjectMapper mapper,
            ReviewStores[] stores,
            UnattributedChecks unattributed,
            BoardReviewExportAdapter reviews) {
        local = OwnedStores.of(operations, stores);
        this.mapper = mapper;
        this.unattributed = unattributed;
        this.reviews = reviews;
    }

    @Override
    public Map<String, Step> stores() {
        return local.steps();
    }

    @Override
    public PersonScope withSources(PersonScope person) {
        return person.withEvidence(person.derivedJobIds(), union(person.derivedCheckIds(), unattributed.of(person)));
    }

    private static List<UUID> union(List<UUID> known, Set<UUID> found) {
        return Stream.concat(known.stream(), found.stream()).distinct().sorted().toList();
    }

    @Override
    public Owner owner() {
        return Owner.REVIEWS;
    }

    @Override
    public List<Section> export(ExportRequest request) {
        if (!(request instanceof Current current)) return local.records((Selected) request);
        return List.of(new Section(
                PortableField.BOARD_REVIEW_CHECKS, mapper.valueToTree(reviews.checks(current.accountId()))));
    }
}
