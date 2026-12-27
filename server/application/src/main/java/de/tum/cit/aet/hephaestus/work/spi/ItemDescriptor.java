package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import java.util.List;
import java.util.Map;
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

    /**
     * For each source that can leave out the words of a person who refuses AI processing, a limitation code that the
     * source also gives for another reason. A reader of a result sees that code in place of the refusal. A source that is
     * not here reads as a part of the work.
     */
    default Map<SourceKind, String> ordinaryGaps() {
        return Map.of();
    }

    ReviewCapabilities reviewCapabilities();
}
