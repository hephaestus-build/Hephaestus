package de.tum.cit.aet.hephaestus.work.integration.core.spi;

import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.AboutRole;
import java.util.List;
import java.util.Set;

public interface ItemDescriptor {
    ItemKind kind();

    String displayName();

    List<ItemEventDefinition> events();

    Set<AboutRole> roles();

    Set<CopyCapability> copyCapabilities();

    boolean reviewable();

    Set<ItemKind> memberKinds();

    ItemEvidence evidence();

    ReviewCapabilities reviewCapabilities();
}
