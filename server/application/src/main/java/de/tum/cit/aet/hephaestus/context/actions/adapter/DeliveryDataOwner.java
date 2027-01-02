package de.tum.cit.aet.hephaestus.context.actions.adapter;

import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionPersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataRows;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
final class DeliveryDataOwner implements DataOwner {
    private final OwnedStores local;
    private final ActionPersonDataCatalog action;

    DeliveryDataOwner(PersonDataRows operations, ActionPersonDataCatalog action) {
        local = OwnedStores.of(operations, action);
        this.action = action;
    }

    @Override
    public Map<String, Step> stores() {
        return local.steps();
    }

    @Override
    public void eraseActions(long accountId) {
        action.eraseAccount(accountId);
    }

    @Override
    public Owner owner() {
        return Owner.DELIVERY;
    }

    @Override
    public List<Section> export(ExportRequest request) {
        if (request instanceof Selected selected) return local.records(selected);
        return List.of();
    }
}
