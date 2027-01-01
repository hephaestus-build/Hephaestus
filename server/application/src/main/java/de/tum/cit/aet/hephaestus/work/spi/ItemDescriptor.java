package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.work.evidence.ReviewPart;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.SourceSections;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

public interface ItemDescriptor extends SourceSections {
    ItemKind kind();

    /** The native revision for parts that share the item's Review version. */
    default ProviderVersion providerVersion(ItemVersion revision) {
        return new ProviderVersion(revision.value());
    }

    /** An imported child declares the required parent kinds in order, from its direct parent to its root. */
    interface Child {
        List<ItemKind> ancestors();
    }

    WorkWords words();

    record WorkWords(String displayName, Words name, Words part, String group, List<String> additionalRoles) {
        public WorkWords(String displayName, Words name, Words part) {
            this(displayName, name, part, displayName, List.of());
        }

        public WorkWords {
            additionalRoles = List.copyOf(additionalRoles);
            if (displayName.isBlank()) throw new IllegalArgumentException("Work needs a display name");
        }
    }

    record Words(String one, String many) {
        public Words {
            if (one.isBlank() || many.isBlank()) throw new IllegalArgumentException("Work needs both word forms");
        }
    }

    List<ItemEventDefinition> events();

    Set<AboutRole> roles();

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
