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
    private final PrivateReviewExportAdapter reviews;

    ReviewsDataOwner(
            ObjectMapper mapper,
            EvidenceFolderPersonDataCatalog evidenceFolder,
            ReviewPeoplePersonDataCatalog people,
            GrowthPointPersonDataCatalog growthPoint,
            ReviewOccasionPersonDataCatalog occasions,
            PrivateReviewExportAdapter reviews) {
        local = OwnedStores.of(evidenceFolder, people, growthPoint, occasions);
        this.mapper = mapper;
        this.reviews = reviews;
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
        return List.of(new Section(
                PortableField.PRIVATE_REVIEW_OBSERVATIONS,
                mapper.valueToTree(reviews.observations(current.accountId()))));
    }
}
