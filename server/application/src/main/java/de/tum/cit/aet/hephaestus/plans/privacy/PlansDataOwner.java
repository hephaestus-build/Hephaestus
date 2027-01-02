package de.tum.cit.aet.hephaestus.plans.privacy;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataRows;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
final class PlansDataOwner implements DataOwner {
    private final OwnedStores local;
    private final MentoringPlanExportAdapter plans;
    private final ObjectMapper mapper;

    PlansDataOwner(
            PersonDataRows operations,
            MentoringPlanPersonDataCatalog catalog,
            MentoringPlanExportAdapter plans,
            ObjectMapper mapper) {
        this.local = OwnedStores.of(operations, catalog);
        this.plans = plans;
        this.mapper = mapper;
    }

    @Override
    public Owner owner() {
        return Owner.PLANS;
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
    public List<Section> export(ExportRequest request) {
        if (request instanceof Frozen frozen) return local.records(frozen);
        var milestones = plans.milestones(((Current) request).accountId());
        return List.of(new Section(PortableField.MENTORING_PLAN_MILESTONES, mapper.valueToTree(milestones)));
    }
}
