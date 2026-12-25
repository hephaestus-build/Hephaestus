package de.tum.cit.aet.hephaestus.connections.provider.slack.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.connections.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventHandler;
import de.tum.cit.aet.hephaestus.connections.provider.slack.webhook.SlackSubjectKeyDeriver;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Handles Slack token revocation from the unified Slack event stream.
 *
 * <p>{@code tokens_revoked} distinguishes revoked token types ({@code event.tokens.bot} vs
 * {@code event.tokens.oauth}): a member revoking their personal Sign-in-with-Slack authorization fires this event
 * with only {@code oauth} entries while the app remains installed and the bot token stays valid. The connection
 * therefore ends only when a <em>bot</em> token was revoked. Hephaestus stores no user token, so it ignores a notice
 * that names only those.
 */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
public class SlackTokensRevokedEventHandler implements ProviderEventHandler<JsonNode> {

    private static final EventTypeKey KEY = new EventTypeKey(IntegrationKind.SLACK, "tokens_revoked");

    private static final Logger log = LoggerFactory.getLogger(SlackTokensRevokedEventHandler.class);

    private final SlackBotTokenRevocationService removals;

    public SlackTokensRevokedEventHandler(SlackBotTokenRevocationService removals) {
        this.removals = removals;
    }

    @Override
    public EventTypeKey key() {
        return KEY;
    }

    @Override
    public Class<JsonNode> payloadType() {
        return JsonNode.class;
    }

    @Override
    public void handle(JsonNode root, EventAttempt attempt) {
        String teamId = SlackSubjectKeyDeriver.teamId(root);
        if (!revokesTheBotToken(teamId, root)) return;
        removals.onUninstall(teamId, KEY.eventType(), root.path("event_id").asString(""), attempt);
    }

    private static boolean revokesTheBotToken(String teamId, JsonNode root) {
        JsonNode botTokens = root.path("event").path("tokens").path("bot");
        if (botTokens.isArray() && !botTokens.isEmpty()) return true;
        log.info("Slack tokens_revoked for team {} revoked no bot token — skipping workspace removal", teamId);
        return false;
    }
}
