package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import java.util.List;
import java.util.Set;

public interface ItemDescriptor {
    ItemKind kind();

    String displayName();

    List<ItemEventDefinition> events();

    Set<AboutRole> roles();

    Set<CopyCapability> copyCapabilities();

    boolean reviewable();

    /** The first cited words for a result must be by the person under review. */
    default boolean requiresAuthoredEvidence() {
        return false;
    }

    Set<ItemKind> memberKinds();

    ItemEvidence evidence();

    ReviewCapabilities reviewCapabilities();
}
