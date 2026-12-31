package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.adapter;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation.SlackConversationIdentityResolver;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.evidence.PersonWorkErased;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores({
    "slack_thread",
    "slack_message",
    "slack_participant_consent",
    "slack_channel_member",
    "slack_channel_consent_event",
    "slack_monitored_channel"
})
@ErasesColumns({
    "slack_message.author_slack_user_id",
    "slack_participant_consent.slack_user_id",
    "slack_channel_member.slack_user_id"
})
public class IntegrationSlackPersonDataCatalog implements PersonDataCatalog.MentorStores {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final IdentityProviderLookup providers;
    private final ApplicationEventPublisher events;

    /** A Slack user ID identifies a person only within its team. */
    private static final String SLACK_USER = """
        EXISTS (SELECT 1 FROM jsonb_to_recordset(CAST(:slackUsers AS jsonb)) AS i("teamId" text,subject text)
          WHERE t.slack_team_id=i."teamId" AND t.slack_user_id=i.subject)
        """;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(
                new SlackThreadPersonDataContributor(jdbc, mapper),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "slack_message",
                        "slack_message",
                        "t.author_account_id = :account OR EXISTS (SELECT 1 FROM jsonb_to_recordset(CAST(:identities"
                                + " AS jsonb)) AS i(\"providerId\" bigint,subject text,\"teamId\" text) JOIN"
                                + " identity_provider_view p ON p.id=i.\"providerId\" WHERE p.type='SLACK' AND"
                                + " p.server_url='https://slack.com' AND i.subject=t.author_slack_user_id AND"
                                + " i.\"teamId\"=t.slack_team_id)",
                        "id,workspace_id,slack_team_id,slack_channel_id,slack_ts,slack_thread_ts,author_slack_user_id,text,edited_at,deleted_at,ingested_at,author_account_id,current_details",
                        "id",
                        "") {
                    @Override
                    public void admitErasure(PersonDataSelection selection, PersonScope scope) {
                        announce(selection);
                    }

                    @Override
                    public long erase(PersonDataSelection selection, PersonScope scope) {
                        announce(selection);
                        return super.erase(selection, scope);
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
                },
                participantConsent(),
                channelMember(),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "slack_channel_consent_event",
                        "slack_channel_consent_event",
                        "t.actor_account_id = :account",
                        "id,workspace_id,slack_channel_id,from_state,to_state,actor_account_id,reason,created_at",
                        "id",
                        "actor_account_id=NULL,reason=NULL"),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "slack_monitored_channel",
                        "slack_monitored_channel",
                        "FALSE",
                        "id,workspace_id,slack_team_id,slack_channel_id,channel_name,consent_state,consent_announced_at,created_at,last_history_synced_ts,history_synced_at,history_gap_ts,last_sync_error",
                        "id",
                        ""));
    }

    /** A session that looked at one of these messages can repeat it, and no look was before the first message. */
    private void announce(PersonDataSelection selection) {
        var messages = selection.rows().stream()
                .map(row -> Long.valueOf(Objects.requireNonNull(row.columns().get("id"))))
                .toArray();
        jdbc.query(
                "SELECT workspace_id,min(to_timestamp(slack_ts::double precision)) FROM slack_message"
                        + " WHERE id=ANY(:messages) GROUP BY workspace_id",
                Map.of("messages", new SqlArrayValue("bigint", messages)),
                (RowCallbackHandler) row -> events.publishEvent(new PersonWorkErased(
                        UUID.randomUUID(), row.getLong(1), row.getTimestamp(2).toInstant())));
    }

    private JdbcPersonDataStore participantConsent() {
        return new JdbcPersonDataStore(
                jdbc,
                mapper,
                "slack_participant_consent",
                "slack_participant_consent",
                SLACK_USER,
                "workspace_id,slack_team_id,slack_user_id,ingestion_opted_out,decided_at",
                "workspace_id,slack_team_id,slack_user_id",
                "") {
            @Override
            public PersonDataSelection select(PersonScope person) {
                return selectUsing(slackUserBinding(person));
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

    /**
     * The channels that the person is in. Slack can say so again until the removal closes the identity, so the step
     * takes the rows that match now too. An export gives only the selected rows that are still there.
     */
    private JdbcPersonDataStore channelMember() {
        String key = "workspace_id,connection_id,slack_team_id,slack_channel_id,slack_user_id";
        return new JdbcPersonDataStore(
                jdbc, mapper, "slack_channel_member", "slack_channel_member", SLACK_USER, key, key, "") {
            @Override
            public PersonDataSelection select(PersonScope person) {
                return selectUsing(slackUserBinding(person));
            }

            @Override
            public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
                return exportMatchingScope(selection, slackUserBinding(frozenScope));
            }

            @Override
            public long erase(PersonDataSelection selection, PersonScope frozenScope) {
                return eraseIncludingCurrentMatches(selection, slackUserBinding(frozenScope));
            }

            @Override
            public boolean selectionMustStayUnchanged() {
                return false;
            }
        };
    }

    private Map<String, Object> slackUserBinding(PersonScope person) {
        return Map.of("slackUsers", mapper.writeValueAsString(slackUsers(person)));
    }

    private List<PersonIdentity> slackUsers(PersonScope person) {
        Long slack = providers
                .findId(IdentityProviderType.SLACK, SlackConversationIdentityResolver.SLACK_SERVER_URL)
                .orElse(null);
        if (slack == null) return List.of();
        return person.identities().stream()
                .filter(identity -> identity.providerId() == slack && identity.teamId() != null)
                .toList();
    }

    /** A Resume can hold both the old workspace/user key and the exact keys that replaced it. */
    private PersonDataSelection participantKeys(PersonDataSelection selection, PersonScope frozenScope) {
        if (selection.rows().isEmpty()) return selection;
        var keys = new LinkedHashSet<PersonDataSelection.RowKey>();
        for (var identity : slackUsers(frozenScope)) {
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
}
