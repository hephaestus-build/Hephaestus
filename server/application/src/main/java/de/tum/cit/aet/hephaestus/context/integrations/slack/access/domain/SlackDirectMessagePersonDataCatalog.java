package de.tum.cit.aet.hephaestus.context.integrations.slack.access.domain;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.LiveJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ProviderTable;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** A grant belongs to the account that gave it, even when the person has no messages in a channel. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@ErasesColumns("slack.direct_message_grant.slack_user_id")
class SlackDirectMessagePersonDataCatalog
        implements PersonDataCatalog.ConversationStores, PersonDataCatalog.ProviderStores {
    @Override
    public List<ProviderTable> providerTables() {
        return List.of(new ProviderTable(
                "slack.direct_message_grant",
                List.of("account_id", "workspace_id"),
                List.of("workspace_id", "connection_id")));
    }

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;

    @Override
    public List<PersonDataCatalog.Store> contributors() {
        return List.of(new LiveJdbcPersonDataStore(
                jdbc,
                mapper,
                "slack_direct_message_grant",
                "slack.direct_message_grant",
                "t.account_id = :account",
                "workspace_id,account_id,connection_id,slack_user_id,granted_at",
                "workspace_id,account_id",
                ""));
    }
}
