package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
final class ReviewsDataOwner implements DataOwner {
    private final OwnedStores local;
    private final ObjectMapper mapper;
    private final BoardReviewExportAdapter reviews;
    private final EvidenceFolderPersonDataCatalog evidenceFolder;

    ReviewsDataOwner(
            ObjectMapper mapper,
            EvidenceFolderPersonDataCatalog evidenceFolder,
            ReviewPeoplePersonDataCatalog people,
            ReviewOccasionPersonDataCatalog occasions,
            BoardReviewExportAdapter reviews) {
        local = OwnedStores.of(evidenceFolder, people, occasions);
        this.mapper = mapper;
        this.reviews = reviews;
        this.evidenceFolder = evidenceFolder;
    }

    @Override
    public Set<String> stores() {
        return local.names();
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
                        mapper.valueToTree(evidenceFolder.ownFeedbackCalls(current.accountId()))));
    }
}
