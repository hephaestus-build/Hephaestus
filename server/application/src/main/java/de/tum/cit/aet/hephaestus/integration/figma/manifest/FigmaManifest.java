package de.tum.cit.aet.hephaestus.integration.figma.manifest;

import de.tum.cit.aet.hephaestus.integration.core.spi.Capability;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationManifest;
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
    public Set<Capability> declaredCapabilities() {
        return Set.of();
    }

    @Override
    public ReviewContribution reviewContribution() {
        return ReviewContribution.none();
    }
}
