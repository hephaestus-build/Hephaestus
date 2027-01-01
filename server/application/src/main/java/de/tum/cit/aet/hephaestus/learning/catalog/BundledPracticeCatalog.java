package de.tum.cit.aet.hephaestus.learning.catalog;

import de.tum.cit.aet.hephaestus.learning.practice.GroupDefinition;
import de.tum.cit.aet.hephaestus.learning.version.CatalogPracticeDocument;
import java.util.List;

public record BundledPracticeCatalog(
        List<BundledEntry<GroupDefinition>> groups, List<BundledEntry<CatalogPracticeDocument>> practices) {
    public BundledPracticeCatalog {
        groups = List.copyOf(groups);
        practices = List.copyOf(practices);
    }

    public record BundledEntry<D>(String slug, D definition, int position) {}
}
