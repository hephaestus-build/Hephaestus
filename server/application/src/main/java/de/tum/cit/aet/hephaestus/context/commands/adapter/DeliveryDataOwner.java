package de.tum.cit.aet.hephaestus.context.commands.adapter;

import de.tum.cit.aet.hephaestus.context.privacy.commands.ActionPersonDataCatalog;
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
    private final SilentModePersonDataCatalog silentMode;

    DeliveryDataOwner(
            PersonDataRows operations, ActionPersonDataCatalog action, SilentModePersonDataCatalog silentMode) {
        local = OwnedStores.of(operations, action, silentMode);
        this.action = action;
        this.silentMode = silentMode;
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
        switch (removal) {
            case EraseActions account -> action.eraseAccount(account.accountId());
            case EraseReferences account -> silentMode.eraseAccount(account.accountId());
            default -> {
                return local.erase(removal);
            }
        }
        return new Done(0);
    }

    @Override
    public Owner owner() {
        return Owner.DELIVERY;
    }

    @Override
    public List<Section> export(ExportRequest request) {
        if (request instanceof Frozen frozen) return local.records(frozen);
        return List.of();
    }
}
