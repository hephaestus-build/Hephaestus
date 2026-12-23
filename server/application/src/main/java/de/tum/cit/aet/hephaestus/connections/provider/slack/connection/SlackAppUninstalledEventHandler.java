package de.tum.cit.aet.hephaestus.connections.provider.slack.connection;

import de.tum.cit.aet.hephaestus.connections.inbox.EventPayloadDeserializer;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Handles the notice that a team removed the app. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
public class SlackAppUninstalledEventHandler extends AbstractSlackRemovalEventHandler {

    public SlackAppUninstalledEventHandler(
            SlackBotTokenRevocationService removals, EventPayloadDeserializer deserializer) {
        super("app_uninstalled", removals, deserializer);
    }
}
