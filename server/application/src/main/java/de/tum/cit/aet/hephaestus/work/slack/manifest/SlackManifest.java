package de.tum.cit.aet.hephaestus.work.slack.manifest;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.Capabilities;
import de.tum.cit.aet.hephaestus.connections.api.Capability;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Per-kind capability declaration for Slack. */
@Component
public class SlackManifest implements IntegrationManifest {

    private final boolean slackEnabled;

    public SlackManifest(@Value("${hephaestus.integration.slack.enabled:false}") boolean slackEnabled) {
        this.slackEnabled = slackEnabled;
    }

    @Override
    public boolean enabled() {
        return slackEnabled;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.SLACK;
    }

    @Override
    public String displayName() {
        return "Slack";
    }

    @Override
    public Capabilities capabilities() {
        return new Capabilities(
                Set.of(Capability.CONNECT, Capability.WEBHOOK_INGEST, Capability.MESSAGING),
                Map.of(
                        Capability.TOKEN_REFRESH,
                        "The Slack app uses a token that does not expire.",
                        Capability.FEEDBACK_DELIVERY,
                        "Hephaestus posts no feedback in a thread that it reviewed.",
                        Capability.INLINE_FEEDBACK,
                        "A Slack message has no lines to comment on."));
    }

    @Override
    public Set<String> webhookPaths() {
        return Set.of("/webhooks/slack", "/webhooks/slack/interactivity");
    }

    /**
     * Conversations do get reviewed, but the descriptor lives with the agent module that projects the
     * thread, and the review is triggered by a scheduler reading quiescence, not by any ingested Slack
     * event — there is no vendor provenance here for Slack to claim.
     */
    @Override
    public ReviewContribution reviewContribution() {
        return new ReviewContribution(Set.of(ThreadEvents.THREAD), Map.of(), Map.of());
    }
}
