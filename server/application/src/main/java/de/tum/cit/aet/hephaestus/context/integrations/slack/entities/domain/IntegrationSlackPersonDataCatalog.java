package de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.identity.SlackTeamUsers;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ProviderTable;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TextErasure;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.WorkspacesStore;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@ErasesColumns({
    "slack.message.author_slack_user_id",
    "slack.participant_consent.slack_user_id",
    "slack.thread.participant_account_ids"
})
public class IntegrationSlackPersonDataCatalog
        implements PersonDataCatalog.ConversationStores, PersonDataCatalog.ProviderStores {
    /** The message {@code t} is of the person. */
    public static final String WRITTEN = """
        t.author_account_id = :account OR EXISTS (SELECT 1 FROM jsonb_to_recordset(CAST(:identities AS jsonb))
            AS i("serverId" bigint,subject text,"teamId" text)
            JOIN integration_server_view p ON p.id=i."serverId"
            WHERE p.type='SLACK' AND p.server_url='https://slack.com' AND EXISTS (SELECT 1 FROM slack.channel ch
                WHERE ch.workspace_id=t.workspace_id AND ch.connection_id=t.connection_id
                  AND ch.slack_team_id=t.slack_team_id AND ch.slack_channel_id=t.slack_channel_id
                  AND ch.server_id=p.id)
              AND i.subject=t.author_slack_user_id AND i."teamId"=t.slack_team_id)\
        """;

    @Override
    public List<ProviderTable> providerTables() {
        return List.of(
                ProviderTable.connection("slack.thread"),
                ProviderTable.connection("slack.message"),
                new ProviderTable(
                        "slack.participant_consent",
                        List.of("slack_team_id", "slack_user_id", "workspace_id"),
                        List.of("workspace_id")),
                new ProviderTable("slack.channel_consent_event", List.of("id"), List.of("workspace_id")),
                ProviderTable.connection("slack.channel"));
    }

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final ActorPlaces places;
    private final IdentityProviderLookup providers;

    @Override
    public List<PersonDataCatalog.Store> contributors() {
        return List.of(
                new WorkspacesStore(places, new SlackThreadPersonDataContributor(jdbc, mapper)),
                new WorkspacesStore(places, new Messages()),
                new WorkspacesStore(places, participantConsent()),
                ActorStore.inWorkspaces(
                        places,
                        new JdbcPersonDataStore(
                                jdbc,
                                mapper,
                                "slack_channel_consent_event",
                                "slack.channel_consent_event",
                                "t.actor_account_id = :account",
                                "id,workspace_id,slack_channel_id,from_state,to_state,actor_account_id,reason,created_at",
                                "id,workspace_id",
                                "actor_account_id=NULL,reason=NULL")),
                new WorkspacesStore(
                        places,
                        new JdbcPersonDataStore(
                                jdbc,
                                mapper,
                                "slack_monitored_channel",
                                "slack.channel",
                                "FALSE",
                                "id,workspace_id,slack_team_id,slack_channel_id,channel_name,consent_state,consent_announced_at,created_at,last_history_synced_ts,history_synced_at,history_gap_ts,last_sync_error",
                                "id,workspace_id",
                                "")));
    }

    private SlackTeamUsers users() {
        return new SlackTeamUsers(providers, mapper);
    }

    private JdbcPersonDataStore participantConsent() {
        return new JdbcPersonDataStore(
                jdbc,
                mapper,
                "slack_participant_consent",
                "slack.participant_consent",
                SlackTeamUsers.ROW,
                "workspace_id,slack_team_id,slack_user_id,ingestion_opted_out,decided_at",
                "workspace_id,slack_team_id,slack_user_id",
                "") {
            @Override
            public PersonDataSelection select(PersonScope person) {
                return selectUsing(users().binding(person));
            }

            @Override
            public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
                // A migrated row gives the effective exclusion and its time. It cannot say who made the choice.
                return super.export(participantKeys(selection, frozenScope), frozenScope);
            }

            @Override
            public long erase(PersonDataSelection selection, PersonScope frozenScope) {
                return super.erase(participantKeys(selection, frozenScope), frozenScope);
            }
        };
    }

    /** A Resume can hold both the old workspace/user key and the exact keys that replaced it. */
    private PersonDataSelection participantKeys(PersonDataSelection selection, PersonScope frozenScope) {
        if (selection.rows().isEmpty()) return selection;
        var keys = new LinkedHashSet<PersonDataSelection.RowKey>();
        for (var identity : users().of(frozenScope)) {
            String team = identity.providerTeamId();
            for (var row : selection.rows()) {
                var columns = row.columns();
                if (!identity.subject().equals(columns.get("slack_user_id"))
                        || !team.equals(columns.getOrDefault("slack_team_id", team))) continue;
                var exact = new LinkedHashMap<>(columns);
                exact.put("slack_team_id", team);
                keys.add(new PersonDataSelection.RowKey(exact));
            }
        }
        return new PersonDataSelection(List.copyOf(keys));
    }

    private final class Messages extends JdbcPersonDataStore {
        Messages() {
            super(
                    jdbc,
                    mapper,
                    "slack_message",
                    "slack.message",
                    WRITTEN,
                    "id,workspace_id,slack_team_id,slack_channel_id,slack_ts,slack_thread_ts,author_slack_user_id,text,edited_at,deleted_at,ingested_at,author_account_id,current_details",
                    "id,workspace_id",
                    "");
        }

        @Override
        public List<JsonNode> export(PersonDataSelection selection, PersonScope scope) {
            var rows = exportMatchingScope(selection, scope);
            for (var entry : rows) {
                if (entry instanceof ObjectNode row) {
                    var details = row.remove("current_details");
                    if (details == null) continue;
                    for (var metadata : details.path("files")) {
                        if (metadata.hasNonNull("name"))
                            row.withArrayProperty("file_names")
                                    .add(metadata.path("name").asString());
                    }
                }
            }
            return rows;
        }
    }

    /**
     * The Slack messages of a person. They only tell the other stores what to look for: the erasure of this table
     * deletes the message after the search.
     */
    @Component
    @ConditionalOnServerRole
    @OwnerScope.StoredOwnerOperation
    @RequiredArgsConstructor
    static class MessageText implements TextErasure.Store {
        private final NamedParameterJdbcTemplate jdbc;
        private final ObjectMapper mapper;
        private final OwnerScope owners;

        @Override
        public Set<String> tables() {
            return Set.of("slack.message");
        }

        @Override
        @Transactional(readOnly = true)
        public void collect(TextErasure.Request request, Consumer<String> words) {
            owners.ofWorkspaceJob(request.workspaceId());
            var bindings = new HashMap<>(JdbcPersonDataStore.parameters(request.person(), mapper));
            bindings.put("workspace", request.workspaceId());
            // A message without text still says that the person took part, so the other stores look for their name.
            jdbc.query(
                    "SELECT t.text FROM slack.message t WHERE t.workspace_id=:workspace AND (%s)".formatted(WRITTEN),
                    bindings,
                    (RowCallbackHandler) row -> words.accept(Objects.requireNonNullElse(row.getString(1), "")));
        }

        @Override
        public long replace(TextErasure.Request request, UnaryOperator<String> redact) {
            return 0;
        }
    }
}
