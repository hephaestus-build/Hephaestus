package de.tum.cit.aet.hephaestus.connections.provider.slack.webhook;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.PersonInDelivery;
import org.springframework.stereotype.Component;

/** A Slack ID counts only in its own team. A stored author counts also when the payload does not name them. */
@Component
public class SlackPersonInDelivery implements PersonInDelivery {

    /** The verified author of the message that a delivery changes, when Slack's change does not name the author. */
    public static final String SOURCE_AUTHOR = "Hephaestus-Slack-Source-Author";

    /** The channel and {@code ts} of the message that a handled row holds, as {@code <channel>/<ts>}. */
    public static final String SOURCE = "Hephaestus-Slack-Source";

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.SLACK;
    }

    @Override
    public String condition() {
        return "CASE WHEN i.\"teamId\" IS NOT NULL AND split_part(t.subject, '.', 2) <> i.\"teamId\" THEN false"
                + " ELSE t.headers->>'" + SOURCE_AUTHOR + "' = i.subject OR " + WHOLE_ID + " END";
    }
}
