package de.tum.cit.aet.hephaestus.context.integrations.slack.privacy.retention;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ProviderTable;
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
@PersonDataStores({"slack_channel_member", "slack_team_member"})
@ErasesColumns({"slack.channel_member.slack_user_id", "slack.team_member.slack_user_id"})
public class SlackChannelMemberPersonDataCatalog
        implements PersonDataCatalog.ConversationStores, PersonDataCatalog.ProviderStores {
    @Override
    public List<ProviderTable> providerTables() {
        return List.of(
                new ProviderTable(
                        "slack.channel_member",
                        List.of("workspace_id", "connection_id", "slack_team_id", "slack_channel_id", "slack_user_id"),
                        List.of("workspace_id", "connection_id", "slack_team_id", "slack_channel_id")),
                new ProviderTable(
                        "slack.team_member",
                        List.of("workspace_id", "connection_id", "slack_team_id", "slack_user_id"),
                        List.of("workspace_id", "connection_id", "slack_team_id")));
    }

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final IdentityProviderLookup providers;

    /**
     * The channels that the person is in. Slack can say so again until the removal closes the identity, so the step
     * takes the rows that match now too. An export gives only the selected rows that are still there.
     */
    @Override
    public List<PersonDataContributor> contributors() {
        var users = new SlackTeamUsers(providers, mapper);
        String teamKey = "workspace_id,connection_id,slack_team_id,slack_user_id";
        String channelKey = "workspace_id,connection_id,slack_team_id,slack_channel_id,slack_user_id";
        return List.of(
                members(users, "slack_channel_member", "slack.channel_member", channelKey, channelKey),
                members(users, "slack_team_member", "slack.team_member", teamKey, teamKey + ",guest"));
    }

    private PersonDataContributor members(
            SlackTeamUsers users, String store, String table, String key, String columns) {
        return new JdbcPersonDataStore(jdbc, mapper, store, table, SlackTeamUsers.ROW, columns, key, "") {
            @Override
            public PersonDataSelection select(PersonScope person) {
                return selectUsing(users.binding(person));
            }

            @Override
            public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
                return exportMatchingScope(selection, users.binding(frozenScope));
            }

            @Override
            public long erase(PersonDataSelection selection, PersonScope frozenScope) {
                return eraseIncludingCurrentMatches(selection, users.binding(frozenScope));
            }

            @Override
            public boolean selectionMustStayUnchanged() {
                return false;
            }
        };
    }
}
