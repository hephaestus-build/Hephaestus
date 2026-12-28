package de.tum.cit.aet.hephaestus.work.figma.manifest;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.Capabilities;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.Capability;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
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
    public Capabilities capabilities() {
        return new Capabilities(
                Set.of(),
                Map.of(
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
    public Set<ItemKind> submittedKinds() {
        return Set.of(new ItemKind(ItemKind.CAPTURED_BOARD));
    }

    @Override
    public ReviewContribution reviewContribution() {
        return ReviewContribution.none();
    }
}
