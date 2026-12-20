package de.tum.cit.aet.hephaestus.practices;

import de.tum.cit.aet.hephaestus.practices.curated.BundledPracticeCatalogLoader;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemKind;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * The source-contract pin that a saved definition keeps. The bundled catalog still pins the predecessor contract, and an
 * unchanged copy of one of its definitions keeps that pin, so adopting a catalog practice changes nothing. Any other
 * saved definition pins the current contract: an edit moves the predecessor pin, and a newly authored definition must
 * already pin the current one (item-source-contract.mdx, Compatible predecessor).
 */
@Component
@RequiredArgsConstructor
public class SourceContractPins {

    private final BundledPracticeCatalogLoader bundled;
    private final PracticeDefinitionValidator validator;

    /** Whether the definition is one of the bundled catalog's own definitions, unchanged. */
    public boolean isBundled(PracticeDefinition definition) {
        return bundled.catalog().practices().stream()
                .anyMatch(entry -> entry.definition().definition().equals(definition));
    }

    /**
     * Validates a definition to save: an unchanged bundled catalog definition may keep the predecessor pin, every other
     * definition must pin the current contract.
     */
    public void validate(ItemKind kind, PracticeDefinition definition) {
        if (isBundled(definition)) validator.validateBundled(kind, definition);
        else validator.validate(kind, definition);
    }

    /**
     * Validates a definition that the catalog holds, as installed or adopted: a stored customization saved before the
     * current contract keeps the predecessor pin while its sources are unchanged.
     */
    public void validateCatalog(ItemKind kind, PracticeDefinition definition) {
        validator.validateBundled(kind, definition);
    }

    /** The definition that an edit saves: a predecessor pin moves to the current contract unless nothing changed. */
    public PracticeDefinition forEdit(PracticeDefinition definition) {
        if (!pinsPredecessor(definition) || isBundled(definition)) return definition;
        var scan = definition.scan();
        return new PracticeDefinition(
                definition.name(),
                definition.reviewOn(),
                definition.appliesWhen(),
                definition.about(),
                current(definition.reads()),
                definition.reviewedBy(),
                definition.criteria(),
                definition.script(),
                scan == null
                        ? null
                        : new ScanDefinition(
                                scan.itemKind(), scan.include(), scan.exclude(), scan.context(), current(scan.reads())),
                definition.lineNotes(),
                definition.guidance(),
                definition.questions());
    }

    private static boolean pinsPredecessor(PracticeDefinition definition) {
        return isPredecessor(definition.reads()) || isPredecessor(scanReads(definition));
    }

    private static boolean isPredecessor(@Nullable PracticeReads reads) {
        return reads != null && reads.contract().equals(ClasspathSourceCatalogRegistry.PREDECESSOR_VERSION_VALUE);
    }

    private static @Nullable PracticeReads scanReads(PracticeDefinition definition) {
        var scan = definition.scan();
        return scan == null ? null : scan.reads();
    }

    private static PracticeReads current(PracticeReads reads) {
        return isPredecessor(reads)
                ? new PracticeReads(ClasspathSourceCatalogRegistry.CURRENT_VERSION_VALUE, reads.sources())
                : reads;
    }
}
