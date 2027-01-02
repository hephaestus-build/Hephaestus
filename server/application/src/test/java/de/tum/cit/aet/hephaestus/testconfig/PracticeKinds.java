package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.context.entities.items.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.learning.spi.PracticeKind;

/** The kind that a practice names for the work of a tool, for a test that starts from the work. */
public final class PracticeKinds {
    private static final IntegrationManifestRegistry TOOLS = ToolManifests.all();

    private PracticeKinds() {}

    public static PracticeKind of(ItemKind kind) {
        return new PracticeKind(TOOLS.common(kind));
    }
}
