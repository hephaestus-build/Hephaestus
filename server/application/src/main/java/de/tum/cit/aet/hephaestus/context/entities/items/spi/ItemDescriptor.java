package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.context.entities.items.ReviewPart;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceSections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

public interface ItemDescriptor extends SourceSections {
    ItemKind kind();

    /** An imported child declares the required parent kinds in order, from its direct parent to its root. */
    interface Child {
        List<ItemKind> ancestors();
    }

    Set<CopyCapability> copyCapabilities();

    boolean reviewable();

    /** Repository work declares the permissions for the item itself, before any linked evidence. */
    interface RepositoryWork {
        Set<RepositoryReadAccess.Feature> repositoryFeatures();
    }

    ItemEvidence evidence();

    ReviewCapabilities reviewCapabilities();

    default List<ReviewPart> reviewParts() {
        return List.of();
    }

    @Override
    default Map<SourceKind, String> sections() {
        return reviewParts().stream().collect(Collectors.toUnmodifiableMap(ReviewPart::kind, ReviewPart::part));
    }
}
