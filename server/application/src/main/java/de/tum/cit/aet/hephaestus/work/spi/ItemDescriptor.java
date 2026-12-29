package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import java.util.List;
import java.util.Set;

public interface ItemDescriptor {
    ItemKind kind();

    WorkWords words();

    default String group() {
        return words().displayName();
    }

    record WorkWords(String displayName, Words name, Words part) {
        public WorkWords {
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

    /** Display vocabulary only. Practice selection uses roles(). */
    default List<String> peopleRoles() {
        return roles().stream().sorted().map(AboutRole::name).toList();
    }

    Set<CopyCapability> copyCapabilities();

    boolean reviewable();

    Set<ItemKind> memberKinds();

    ItemEvidence evidence();

    ReviewCapabilities reviewCapabilities();
}
