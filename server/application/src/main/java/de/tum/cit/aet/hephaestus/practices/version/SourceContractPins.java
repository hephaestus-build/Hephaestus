package de.tum.cit.aet.hephaestus.practices.version;

import de.tum.cit.aet.hephaestus.practices.catalog.BundledPracticeCatalogLoader;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.util.List;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * The source-contract pins that a saved definition keeps. The review digest covers a pin, so a pin that moves without a
 * changed source would make every result of the practice old. A save therefore keeps the pin of the version before it
 * while the sources stay the same and the current contract accepts that pin (item-source-contract.mdx, Compatible
 * earlier versions).
 */
@Component
@RequiredArgsConstructor
public class SourceContractPins {

    private final BundledPracticeCatalogLoader bundled;
    private final PracticeDefinitionValidator validator;
    private final ClasspathSourceCatalogRegistry sources;

    /** Whether the definition is one of the bundled catalog's own definitions, unchanged. */
    public boolean isBundled(PracticeDefinition definition) {
        return bundled.catalog().practices().stream()
                .anyMatch(entry -> entry.definition().definition().equals(definition));
    }

    /**
     * Validates a new definition: an unchanged bundled catalog definition may keep an earlier pin, every other
     * definition must pin the current contract.
     */
    public void validate(ItemKind kind, PracticeDefinition definition) {
        if (isBundled(definition)) validator.validateBundled(kind, definition);
        else validator.validate(kind, definition);
    }

    /**
     * Validates a definition that may keep an earlier pin: one that the catalog holds, or the result of
     * {@link #forEdit} or {@link #forCatalog}.
     */
    public void validateKeepingPin(ItemKind kind, PracticeDefinition definition) {
        validator.validateBundled(kind, definition);
    }

    /** A definition to save without a version before it: an earlier pin moves unless the definition is bundled. */
    public PracticeDefinition forNew(PracticeDefinition definition) {
        return isBundled(definition) ? definition : with(definition, moved(definition.reads()));
    }

    /**
     * The definition that an edit of {@code current} saves. Changed sources pin the current contract, unless the
     * definition is bundled.
     */
    public PracticeDefinition forEdit(PracticeDefinition current, PracticeDefinition requested) {
        boolean fromBundled = bundled.catalog().practices().stream()
                .anyMatch(entry -> same(entry.definition().definition(), requested));
        return keepingPins(current, requested, fromBundled ? UnaryOperator.identity() : SourceContractPins::moved);
    }

    /** As {@link #forEdit}, for a definition that the catalog holds: changed sources keep the catalog's pin. */
    public PracticeDefinition forCatalog(PracticeDefinition current, PracticeDefinition requested) {
        return keepingPins(current, requested, UnaryOperator.identity());
    }

    /** What the catalog offers over {@code base} and {@code current}. An accepted pin of the same sources is no change. */
    public List<PracticeDefinitionMerge.FieldChange> changes(
            @Nullable PracticeDefinition base, PracticeDefinition current, PracticeDefinition offered) {
        return PracticeDefinitionMerge.changes(
                base == null ? null : comparable(base), comparable(current), comparable(offered));
    }

    /** The definition with every accepted pin at the current contract. Only for comparison, never to save. */
    public PracticeDefinition comparable(PracticeDefinition definition) {
        return accepts(definition.reads()) ? with(definition, moved(definition.reads())) : definition;
    }

    /** Whether two definitions are the same, apart from accepted pins of the same sources. */
    public boolean same(PracticeDefinition one, PracticeDefinition other) {
        return comparable(one).equals(comparable(other));
    }

    /** The definition with each accepted pin: every form that {@link #same} takes as this definition. */
    public List<PracticeDefinition> acceptedForms(PracticeDefinition definition) {
        return acceptedPins(definition.reads())
                .map(reads -> with(definition, reads))
                .toList();
    }

    private Stream<PracticeReads> acceptedPins(PracticeReads reads) {
        if (!accepts(reads)) return Stream.of(reads);
        return Stream.concat(
                        ClasspathSourceCatalogRegistry.EARLIER_VERSIONS.stream(),
                        Stream.of(ClasspathSourceCatalogRegistry.CURRENT_VERSION_VALUE))
                .map(contract -> new PracticeReads(contract, reads.sources()))
                .filter(this::accepts);
    }

    /** Whether two catalog documents are the same, apart from accepted pins of the same sources. */
    public boolean same(@Nullable CatalogPracticeDocument one, @Nullable CatalogPracticeDocument other) {
        if (one == null || other == null) return one == null && other == null;
        return comparable(one).equals(comparable(other));
    }

    private CatalogPracticeDocument comparable(CatalogPracticeDocument document) {
        return new CatalogPracticeDocument(
                document.kind(), document.groupSlug(), comparable(document.definition()), document.workflow());
    }

    private PracticeDefinition keepingPins(
            PracticeDefinition current, PracticeDefinition requested, UnaryOperator<PracticeReads> changed) {
        var reads = current.reads();
        var next = requested.reads();
        return reads.sources().equals(next.sources()) && accepts(reads) && accepts(next)
                ? with(requested, reads)
                : with(requested, changed.apply(next));
    }

    private boolean accepts(PracticeReads reads) {
        return sources.acceptsPin(
                reads.contract(),
                reads.sources().stream().map(PracticeReadSource::source).toList());
    }

    private static PracticeReads moved(PracticeReads reads) {
        return ClasspathSourceCatalogRegistry.EARLIER_VERSIONS.contains(reads.contract())
                ? new PracticeReads(ClasspathSourceCatalogRegistry.CURRENT_VERSION_VALUE, reads.sources())
                : reads;
    }

    private static PracticeDefinition with(PracticeDefinition definition, PracticeReads reads) {
        return new PracticeDefinition(
                definition.name(),
                definition.reviewOn(),
                definition.appliesWhen(),
                definition.about(),
                reads,
                definition.reviewedBy(),
                definition.criteria(),
                definition.script(),
                definition.lineNotes(),
                definition.guidance());
    }
}
