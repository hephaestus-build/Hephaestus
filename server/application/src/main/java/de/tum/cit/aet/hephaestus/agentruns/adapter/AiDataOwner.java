package de.tum.cit.aet.hephaestus.agentruns.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Done;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.EraseReferences;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.agentruns.spi.ModelSettingsAttribution;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
final class AiDataOwner implements DataOwner {
    private final OwnedStores local;
    private final ModelSettingsAttribution settings;

    AiDataOwner(AgentPersonDataCatalog catalog, ModelSettingsAttribution settings) {
        local = OwnedStores.of(catalog);
        this.settings = settings;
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
        if (!(removal instanceof EraseReferences account)) return local.erase(removal);
        settings.eraseAccount(account.accountId());
        return new Done(0);
    }

    @Override
    public Owner owner() {
        return Owner.AI;
    }

    @Override
    public List<Section> export(ExportRequest request) {
        if (request instanceof Frozen frozen) return local.records(frozen);
        // Model calls, job records and transcripts belong to access requests.
        return List.of();
    }
}
