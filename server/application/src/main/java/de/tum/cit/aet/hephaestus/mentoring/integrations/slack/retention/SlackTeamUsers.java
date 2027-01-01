package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.retention;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation.SlackConversationIdentityResolver;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.ObjectMapper;

/** The Slack users that a person is. A Slack user ID identifies a person only within its team. */
public record SlackTeamUsers(IdentityProviderLookup providers, ObjectMapper mapper) {
    /** A row {@code t} of one of the users in {@link #binding}. */
    public static final String ROW = """
        EXISTS (SELECT 1 FROM jsonb_to_recordset(CAST(:slackUsers AS jsonb)) AS i("teamId" text,subject text)
          WHERE t.slack_team_id=i."teamId" AND t.slack_user_id=i.subject)
        """;

    public Map<String, Object> binding(PersonScope person) {
        return Map.of("slackUsers", mapper.writeValueAsString(of(person)));
    }

    public List<PersonIdentity> of(PersonScope person) {
        Long slack = providers
                .findId(IdentityProviderType.SLACK, SlackConversationIdentityResolver.SLACK_SERVER_URL)
                .orElse(null);
        if (slack == null) return List.of();
        return person.identities().stream()
                .filter(identity -> identity.serverId() == slack && identity.teamId() != null)
                .toList();
    }
}
