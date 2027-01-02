package de.tum.cit.aet.hephaestus.notifications.privacy;

import de.tum.cit.aet.hephaestus.notifications.subscriptions.NotificationAccountErasureAdapter;
import de.tum.cit.aet.hephaestus.notifications.subscriptions.NotificationPreferencesExportAdapter;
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
final class NotificationsDataOwner implements DataOwner {
    private final OwnedStores local;
    private final NotificationPreferencesExportAdapter preferences;
    private final NotificationAccountErasureAdapter erasure;
    private final ObjectMapper mapper;

    NotificationsDataOwner(
            PersonDataRows operations,
            NotificationPreferencesPersonDataCatalog subscriptions,
            NotificationPreferencesExportAdapter preferences,
            NotificationAccountErasureAdapter erasure,
            ObjectMapper mapper) {
        local = OwnedStores.of(operations, subscriptions);
        this.preferences = preferences;
        this.erasure = erasure;
        this.mapper = mapper;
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
        erasure.eraseAccount(account.accountId());
        return new Done(0);
    }

    @Override
    public Owner owner() {
        return Owner.NOTIFICATIONS;
    }

    @Override
    public List<Section> export(ExportRequest request) {
        if (!(request instanceof Current current)) return local.records((Frozen) request);
        return List.of(new Section(
                PortableField.NOTIFICATION_PREFERENCES,
                mapper.valueToTree(preferences.preferences(current.accountId()))));
    }
}
