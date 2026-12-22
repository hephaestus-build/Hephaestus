package de.tum.cit.aet.hephaestus.work.outline.manifest;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.Capabilities;
import de.tum.cit.aet.hephaestus.connections.api.Capability;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Per-kind capability declaration for Outline. */
@Component
public class OutlineManifest implements IntegrationManifest {

    private final boolean outlineEnabled;

    public OutlineManifest(@Value("${hephaestus.integration.outline.enabled:false}") boolean outlineEnabled) {
        this.outlineEnabled = outlineEnabled;
    }

    @Override
    public boolean enabled() {
        return outlineEnabled;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.OUTLINE;
    }

    @Override
    public String displayName() {
        return "Outline";
    }

    @Override
    public Capabilities capabilities() {
        return new Capabilities(
                Set.of(Capability.CONNECT, Capability.WEBHOOK_INGEST),
                Map.of(
                        Capability.TOKEN_REFRESH,
                        "Hephaestus cannot renew an Outline API key. A workspace admin replaces it.",
                        Capability.FEEDBACK_DELIVERY,
                        "Hephaestus only reads Outline documents.",
                        Capability.INLINE_FEEDBACK,
                        "Hephaestus only reads Outline documents.",
                        Capability.MESSAGING,
                        "Outline has no conversations."));
    }

    @Override
    public Set<String> webhookPaths() {
        return Set.of("/webhooks/outline/**");
    }

    /**
     * No delivery lanes: Outline's API could take a document comment, but no {@code SummaryChannel}
     * implements it, so feedback lands on the Hephaestus surface instead.
     */
    @Override
    public ReviewContribution reviewContribution() {
        return new ReviewContribution(
                Set.of(DocumentEvents.DOCUMENT),
                Map.of(
                        DocumentEvents.DOCUMENT,
                        Set.of(DocumentEvents.PUBLISHED, DocumentEvents.UPDATED, DocumentEvents.ARCHIVED)),
                Map.of());
    }
}
