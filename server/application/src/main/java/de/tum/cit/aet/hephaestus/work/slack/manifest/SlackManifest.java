package de.tum.cit.aet.hephaestus.work.slack.manifest;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.Capability;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadDiscussion;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.work.spi.Capabilities;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.SourceOperationManifest;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Per-kind capability declaration for Slack. */
@Component
public class SlackManifest implements SourceOperationManifest {
    private final ObjectProvider<ThreadDiscussion> discussions;

    public SlackManifest(ObjectProvider<ThreadDiscussion> discussions) {
        this.discussions = discussions;
    }

    @Override
    public Optional<Reader> reader(ItemKind kind) {
        return ThreadEvents.THREAD.equals(kind) ? Optional.ofNullable(discussions.getIfAvailable()) : Optional.empty();
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.SLACK;
    }

    @Override
    public Capabilities capabilities() {
        return new Capabilities(
                Set.of(Capability.WEBHOOK_INGEST, Capability.MESSAGING),
                Map.of(
                        Capability.TOKEN_REFRESH,
                        "The Slack app uses a token that does not expire.",
                        Capability.FEEDBACK_DELIVERY,
                        "Hephaestus posts no feedback in a thread that it reviewed.",
                        Capability.INLINE_FEEDBACK,
                        "A Slack message has no lines to comment on."));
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
