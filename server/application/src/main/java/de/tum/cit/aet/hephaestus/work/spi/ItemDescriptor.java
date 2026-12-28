package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import java.util.List;
import java.util.Set;

public interface ItemDescriptor {
    ItemKind kind();

    String displayName();

    WorkWords words();

    record WorkWords(Words name, Words part) {}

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

    ItemEvidence evidence();

    ReviewCapabilities reviewCapabilities();
}
