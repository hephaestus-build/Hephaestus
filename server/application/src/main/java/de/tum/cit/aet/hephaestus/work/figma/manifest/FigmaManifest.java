package de.tum.cit.aet.hephaestus.work.figma.manifest;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.Capabilities;
import de.tum.cit.aet.hephaestus.connections.provider.Capability;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/** Plugin submissions work independently of the server connection (ADR 0185). */
@Component
public class FigmaManifest implements IntegrationManifest {
    @Override
    public IntegrationKind kind() {
        return IntegrationKind.FIGMA;
    }

    @Override
    public String displayName() {
        return "Figma";
    }

    @Override
    public boolean enabled() {
        // A server read requires a member grant. No workspace credential can enable it.
        return false;
    }

    @Override
    public Capabilities capabilities() {
        return new Capabilities(
                Set.of(),
                Map.of(
                        Capability.CONNECT,
                        "A person pairs the plugin with their account. No workspace connects to Figma.",
                        Capability.WEBHOOK_INGEST,
                        "A person submits each selection, so Figma reports no changes.",
                        Capability.TOKEN_REFRESH,
                        "Hephaestus stores no Figma token for a workspace.",
                        Capability.FEEDBACK_DELIVERY,
                        "Feedback appears in the plugin. The file can hold a button and a source key, but no feedback.",
                        Capability.INLINE_FEEDBACK,
                        "A Figma selection has no lines to comment on.",
                        Capability.MESSAGING,
                        "Figma has no conversations."));
    }

    @Override
    public ReviewContribution reviewContribution() {
        return ReviewContribution.none();
    }
}
