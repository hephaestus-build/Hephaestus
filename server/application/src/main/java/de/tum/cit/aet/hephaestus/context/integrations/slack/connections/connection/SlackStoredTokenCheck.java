package de.tum.cit.aet.hephaestus.context.integrations.slack.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageGrant;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionTokenStateDTO;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply.ThrottleException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply.Throttled;
import de.tum.cit.aet.hephaestus.context.connections.integrations.StoredTokenCheck;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.credential.SlackGrants;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.credential.SlackTokenAnswer;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.credential.SlackTokenAnswers;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Asks Slack whether it accepts the stored bot token, and which of the requested scopes the token lacks. A token keeps
 * the scopes of its own authorization, so a Slack app installed before a scope was added fails that scope's calls until
 * an admin reconnects Slack.
 */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true", matchIfMissing = false)
@RequiredArgsConstructor
class SlackStoredTokenCheck implements StoredTokenCheck {
    private final SlackGrants grants;
    private final SlackTokenAnswers answers;
    private final SlackOAuthClient slack;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.SLACK;
    }

    @Override
    public Answer check(long workspaceId, long connectionId) {
        MessageGrant grant = grants.find(workspaceId)
                .filter(found -> found.connectionId() == connectionId)
                .orElseThrow(() -> notFound(connectionId));
        String token = tokenOf(grant);
        Set<String> granted;
        try {
            granted = slack.grantedScopes(grant.teamId(), token);
        } catch (SlackOAuthException e) {
            var answer = SlackTokenAnswer.of(e.error());
            answers.answered(workspaceId, token, answer);
            return switch (answer) {
                case REFUSED, ENDED ->
                    new Answer.Known(new ConnectionTokenStateDTO(false, null, null, null, null, null));
                case ACCEPTED, OTHER -> new Answer.Unknown(unanswered(e));
            };
        }
        answers.answered(workspaceId, token, SlackTokenAnswer.ACCEPTED);
        List<String> missing = SlackConnectionStrategy.DEFAULT_SCOPES.stream()
                .filter(scope -> !granted.contains(scope))
                .sorted()
                .toList();
        return new Answer.Known(new ConnectionTokenStateDTO(true, missing, null, null, null, null));
    }

    private String tokenOf(MessageGrant grant) {
        try {
            return grants.token(grant).token();
        } catch (ConnectionEndedException ended) {
            var missing = notFound(grant.connectionId());
            missing.initCause(ended);
            throw missing;
        }
    }

    private static TokenCheck.Answer.Unanswered unanswered(SlackOAuthException failure) {
        if (failure.getCause() instanceof ThrottleException limited)
            return new TokenCheck.Answer.Unanswered(
                    "Slack limits requests and did not answer about this token", new Throttled(limited.until()));
        return new TokenCheck.Answer.Unanswered(
                "scopes_not_reported".equals(failure.error())
                        ? "Slack did not say which permissions this token has"
                        : "Slack did not answer about this token");
    }

    private static EntityNotFoundException notFound(long connectionId) {
        return new EntityNotFoundException("Slack connection", Long.toString(connectionId));
    }
}
