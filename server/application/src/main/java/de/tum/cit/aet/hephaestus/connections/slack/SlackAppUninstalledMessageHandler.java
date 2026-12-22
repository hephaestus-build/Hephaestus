package de.tum.cit.aet.hephaestus.connections.slack;

import de.tum.cit.aet.hephaestus.connections.inbox.EventPayloadDeserializer;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Handles the notice that a team removed the app. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
public class SlackAppUninstalledMessageHandler extends AbstractSlackRemovalMessageHandler {

    public SlackAppUninstalledMessageHandler(SlackUninstallService removals, EventPayloadDeserializer deserializer) {
        super("app_uninstalled", removals, deserializer);
    }
}
