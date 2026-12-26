package de.tum.cit.aet.hephaestus.mentor.slack.adapter;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.LiveJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackStoredConnections;
import de.tum.cit.aet.hephaestus.mentor.slack.conversation.SlackConversationIdentityResolver;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores({
    "slack_thread",
    "slack_message",
    "slack_participant_consent",
    "slack_channel_consent_event",
    "slack_monitored_channel",
    "slack_personal_context_grant"
})
@ErasesColumns({
    "slack_message.author_slack_user_id",
    "slack_participant_consent.slack_user_id",
    "slack_personal_context_grant.slack_user_id"
})
public class IntegrationSlackPersonDataCatalog implements PersonDataCatalog.MentorStores {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final IdentityProviderLookup providers;
    private final SlackStoredConnections slackStoredConnections;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(
                new SlackThreadPersonDataContributor(jdbc, mapper),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "slack_message",
                        "slack_message",
                        "t.author_account_id = :account OR EXISTS (SELECT 1 FROM jsonb_to_recordset(CAST(:identities AS jsonb)) AS i(\"providerId\" bigint,subject text,\"teamId\" text) JOIN identity_provider_view p ON p.id=i.\"providerId\" WHERE p.type='SLACK' AND p.server_url='https://slack.com' AND i.subject=t.author_slack_user_id AND i.\"teamId\"=t.slack_team_id)",
                        "id,workspace_id,slack_team_id,slack_channel_id,slack_ts,slack_thread_ts,author_slack_user_id,text,edited_at,deleted_at,ingested_at,author_account_id",
                        "id",
                        "",
                        -60),
                new LiveJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "slack_personal_context_grant",
                        "slack_personal_context_grant",
                        "t.account_id = :account",
                        "id,workspace_id,account_id,connection_id,team_id,slack_user_id,generation,terms_version,granted_at,revoked_at",
                        "id",
                        "",
                        -45),
                participantConsent(),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "slack_channel_consent_event",
                        "slack_channel_consent_event",
                        "t.actor_account_id = :account",
                        "id,workspace_id,slack_channel_id,from_state,to_state,actor_account_id,reason,created_at",
                        "id",
                        "actor_account_id=NULL,reason=NULL",
                        -40),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "slack_monitored_channel",
                        "slack_monitored_channel",
                        "FALSE",
                        "id,workspace_id,slack_team_id,slack_channel_id,channel_name,consent_state,consent_announced_at,created_at,last_history_synced_ts,history_synced_at,history_gap_ts,last_sync_error",
                        "id",
                        "",
                        0));
    }

    /** A choice names no team. It is of every team that its workspace ever had a connection to. */
    private JdbcPersonDataStore participantConsent() {
        return new JdbcPersonDataStore(
                jdbc,
                mapper,
                "slack_participant_consent",
                "slack_participant_consent",
                """
                EXISTS (SELECT 1 FROM jsonb_to_recordset(CAST(:slackUsers AS jsonb)) AS i("workspaceId" bigint,subject text)
                  WHERE t.workspace_id=i."workspaceId" AND t.slack_user_id=i.subject)
                """,
                "workspace_id,slack_user_id,ingestion_opted_out,decided_at",
                "workspace_id,slack_user_id",
                "",
                -40) {
            @Override
            public PersonDataSelection select(PersonScope person) {
                return selectUsing(Map.of("slackUsers", mapper.writeValueAsString(slackUsers(person))));
            }
        };
    }

    private record SlackUser(long workspaceId, String subject) {}

    private List<SlackUser> slackUsers(PersonScope person) {
        Long slack = providers
                .findId(IdentityProviderType.SLACK, SlackConversationIdentityResolver.SLACK_SERVER_URL)
                .orElse(null);
        if (slack == null) return List.of();
        Map<String, List<String>> subjectsByTeam = person.identities().stream()
                .filter(identity -> identity.providerId() == slack
                        && !identity.providerTeamId().isEmpty())
                .collect(Collectors.groupingBy(
                        PersonIdentity::providerTeamId,
                        Collectors.mapping(PersonIdentity::subject, Collectors.toList())));
        return slackStoredConnections.findWorkspacesOfTeams(subjectsByTeam.keySet()).stream()
                .flatMap(workspace -> subjectsByTeam.getOrDefault(workspace.teamId(), List.of()).stream()
                        .map(subject -> new SlackUser(workspace.workspaceId(), subject)))
                .toList();
    }
}
