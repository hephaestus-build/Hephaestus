package de.tum.cit.aet.hephaestus.actions.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataRows;
import de.tum.cit.aet.hephaestus.actions.notification.preferences.NotificationAccountErasureAdapter;
import de.tum.cit.aet.hephaestus.actions.notification.preferences.NotificationPreferencesExportAdapter;
import de.tum.cit.aet.hephaestus.actions.notification.preferences.adapter.NotificationPreferencesPersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
final class DeliveryDataOwner implements DataOwner {
    private final OwnedStores local;
    private final ActionPersonDataCatalog action;
    private final SilentModePersonDataCatalog silentMode;
    private final NotificationAccountErasureAdapter notifications;
    private final ObjectMapper mapper;
    private final NotificationPreferencesExportAdapter preferences;

    DeliveryDataOwner(
            PersonDataRows operations,
            ObjectMapper mapper,
            ActionPersonDataCatalog action,
            NotificationPreferencesPersonDataCatalog notificationPreferences,
            SilentModePersonDataCatalog silentMode,
            NotificationPreferencesExportAdapter preferences,
            NotificationAccountErasureAdapter notifications) {
        local = OwnedStores.of(operations, action, notificationPreferences, silentMode);
        this.mapper = mapper;
        this.preferences = preferences;
        this.action = action;
        this.silentMode = silentMode;
        this.notifications = notifications;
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
            case EraseReferences account -> {
                silentMode.eraseAccount(account.accountId());
                notifications.eraseAccount(account.accountId());
            }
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
        if (!(request instanceof Current current)) return local.records((Frozen) request);
        return List.of(new Section(
                PortableField.NOTIFICATION_PREFERENCES,
                mapper.valueToTree(preferences.preferences(current.accountId()))));
    }
}
