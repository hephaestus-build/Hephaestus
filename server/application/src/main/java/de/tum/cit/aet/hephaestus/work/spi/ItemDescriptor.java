package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import java.util.List;
import java.util.Set;

public interface ItemDescriptor {
    ItemKind kind();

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

    Set<ItemKind> memberKinds();

    /** The repository permissions for the work itself. Empty for kinds that do not declare repository access. */
    default Set<RepositoryReadAccess.Feature> repositoryFeatures() {
        return Set.of();
    }

    ItemEvidence evidence();

    ReviewCapabilities reviewCapabilities();
}
