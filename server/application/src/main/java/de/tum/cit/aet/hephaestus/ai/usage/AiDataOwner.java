package de.tum.cit.aet.hephaestus.ai.usage;

import de.tum.cit.aet.hephaestus.ai.models.ModelSettingsDataCatalog;
import de.tum.cit.aet.hephaestus.ai.models.spi.ModelSettingsAttribution;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataRows;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
final class AiDataOwner implements DataOwner {
    private final OwnedStores local;
    private final ModelSettingsAttribution settings;

    AiDataOwner(
            PersonDataRows operations,
            UsageDataCatalog usage,
            ModelSettingsDataCatalog models,
            ModelSettingsAttribution settings) {
        local = OwnedStores.of(operations, models, usage);
        this.settings = settings;
    }

    @Override
    public Map<String, Step> stores() {
        return local.steps();
    }

    @Override
    public void eraseReferences(long accountId) {
        settings.eraseAccount(accountId);
    }

    @Override
    public Owner owner() {
        return Owner.AI;
    }

    @Override
    public List<Section> export(ExportRequest request) {
        if (request instanceof Selected selected) return local.records(selected);
        // Model calls, job records and transcripts belong to access requests.
        return List.of();
    }
}
