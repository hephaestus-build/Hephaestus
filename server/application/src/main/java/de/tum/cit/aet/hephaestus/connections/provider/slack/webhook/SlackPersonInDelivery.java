package de.tum.cit.aet.hephaestus.connections.provider.slack.webhook;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.PersonInDelivery;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackEventHeaders;
import org.springframework.stereotype.Component;

/**
 * A Slack ID counts only in its own team. A stored author counts also when the payload does not name them. The subject of
 * a direct message names its author, also after the payload is emptied.
 */
@Component
public class SlackPersonInDelivery implements PersonInDelivery {

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.SLACK;
    }

    @Override
    public String condition() {
        return "CASE WHEN i.\"teamId\" IS NOT NULL AND split_part(t.subject, '.', 2) <> i.\"teamId\" THEN false"
                + " ELSE split_part(t.subject, '.', 3) = i.subject"
                + " OR t.headers->>'" + SlackEventHeaders.SOURCE_AUTHOR + "' = i.subject OR " + WHOLE_ID + " END";
    }
}
