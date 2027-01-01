package de.tum.cit.aet.hephaestus.notifications.subscriptions.adapter;

import de.tum.cit.aet.hephaestus.context.commands.spi.DeliveryPersonData;
import de.tum.cit.aet.hephaestus.notifications.subscriptions.NotificationAccountErasureAdapter;
import de.tum.cit.aet.hephaestus.notifications.subscriptions.NotificationPreferencesExportAdapter;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores({"notification_subscription"})
public class NotificationPreferencesPersonDataCatalog implements DeliveryPersonData {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final NotificationPreferencesExportAdapter export;
    private final NotificationAccountErasureAdapter erasure;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(new JdbcPersonDataStore(
                jdbc,
                mapper,
                "notification_subscription",
                "notification_subscription",
                "t.account_id = :account",
                "id,account_id,kind,enabled,enabled_since",
                "id",
                ""));
    }

    @Override
    public JsonNode preferences(long accountId, ObjectMapper mapper) {
        return mapper.valueToTree(export.preferences(accountId));
    }

    @Override
    public void eraseAccount(long accountId) {
        erasure.eraseAccount(accountId);
    }
}
