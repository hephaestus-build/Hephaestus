package de.tum.cit.aet.hephaestus.connections.provider.slack.connection;

import de.tum.cit.aet.hephaestus.connections.event.EventPayloadDeserializer;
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
public class SlackTokensRevokedEventHandler extends AbstractSlackRemovalEventHandler {

    private static final Logger log = LoggerFactory.getLogger(SlackTokensRevokedEventHandler.class);

    public SlackTokensRevokedEventHandler(
            SlackBotTokenRevocationService removals, EventPayloadDeserializer deserializer) {
        super("tokens_revoked", removals, deserializer);
    }

    @Override
    boolean concernsTheBot(String teamId, JsonNode root) {
        JsonNode botTokens = root.path("event").path("tokens").path("bot");
        if (botTokens.isArray() && !botTokens.isEmpty()) return true;
        log.info("Slack tokens_revoked for team {} revoked no bot token — skipping workspace removal", teamId);
        return false;
    }
}
