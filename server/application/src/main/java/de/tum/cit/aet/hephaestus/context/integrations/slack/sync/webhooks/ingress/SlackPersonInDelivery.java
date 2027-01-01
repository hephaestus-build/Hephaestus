package de.tum.cit.aet.hephaestus.context.integrations.slack.sync.webhooks.ingress;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PersonInDelivery;
import org.springframework.stereotype.Component;

/**
 * A Slack ID counts only in its own team. The subject of a direct message names its author after the payload is emptied.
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
                + " OR " + WHOLE_ID + " END";
    }
}
