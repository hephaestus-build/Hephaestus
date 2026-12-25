package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
final class ReviewsDataOwner extends OwnedStores implements DataOwner {
    private final ObjectMapper mapper;
    private final PrivateReviewExportAdapter reviews;

    ReviewsDataOwner(
            ObjectMapper mapper,
            EvidenceFolderPersonDataCatalog evidenceFolder,
            GrowthPointPersonDataCatalog growthPoint,
            PrivateReviewExportAdapter reviews) {
        super(evidenceFolder, growthPoint);
        this.mapper = mapper;
        this.reviews = reviews;
    }

    @Override
    public Owner owner() {
        return Owner.REVIEWS;
    }

    @Override
    public List<Section> export(ExportRequest request) {
        if (!(request instanceof Current current)) return records((Frozen) request);
        return List.of(new Section(
                PortableField.PRIVATE_REVIEW_OBSERVATIONS,
                mapper.valueToTree(reviews.observations(current.accountId()))));
    }
}
