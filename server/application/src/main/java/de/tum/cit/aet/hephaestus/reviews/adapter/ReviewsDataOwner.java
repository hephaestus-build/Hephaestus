package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
final class ReviewsDataOwner implements DataOwner {
    private final OwnedStores local;
    private final ObjectMapper mapper;
    private final BoardReviewExportAdapter reviews;

    ReviewsDataOwner(
            ObjectMapper mapper,
            EvidenceFolderPersonDataCatalog evidenceFolder,
            ReviewOccasionPersonDataCatalog occasions,
            BoardReviewExportAdapter reviews) {
        local = OwnedStores.of(evidenceFolder, occasions);
        this.mapper = mapper;
        this.reviews = reviews;
    }

    @Override
    public Map<String, Policy> stores() {
        return local.policies();
    }

    @Override
    public Found find(Search search) {
        return local.find(search);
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
        return List.of(new Section(
                PortableField.BOARD_REVIEW_OBSERVATIONS,
                mapper.valueToTree(reviews.observations(current.accountId()))));
    }
}
