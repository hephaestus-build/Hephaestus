package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.LiveJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ProviderTable;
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
@PersonDataStores("slack_personal_context_grant")
@ErasesColumns("slack.personal_context_grant.slack_user_id")
public class SlackPersonalContextPersonDataCatalog
        implements PersonDataCatalog.ConversationStores, PersonDataCatalog.ProviderStores {
    @Override
    public List<ProviderTable> providerTables() {
        return List.of(ProviderTable.connection("slack.personal_context_grant"));
    }

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(new LiveJdbcPersonDataStore(
                jdbc,
                mapper,
                "slack_personal_context_grant",
                "slack.personal_context_grant",
                "t.account_id = :account",
                "id,workspace_id,account_id,connection_id,team_id,slack_user_id,generation,terms_version,granted_at,revoked_at",
                "id",
                ""));
    }
}
