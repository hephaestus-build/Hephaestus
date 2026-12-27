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
 * earlier versions). The reads of the item and the reads of a scan each keep their own pin.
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
        return isBundled(definition) ? definition : withPins(definition, SourceContractPins::moved);
    }

    /**
     * The definition that an edit of {@code current} saves. Changed sources pin the current contract, unless the
     * definition is bundled. A bundled definition that already kept one pin still counts as bundled, so the result of
     * this method is its own result.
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
        return withPins(definition, reads -> accepts(reads) ? moved(reads) : reads);
    }

    /** Whether two definitions are the same, apart from accepted pins of the same sources. */
    public boolean same(PracticeDefinition one, PracticeDefinition other) {
        return comparable(one).equals(comparable(other));
    }

    /** Whether two reads are the same sources, each at an accepted pin or both at the same one. */
    boolean sameReads(PracticeReads one, PracticeReads other) {
        return one.sources().equals(other.sources())
                && (one.contract().equals(other.contract()) || (accepts(one) && accepts(other)));
    }

    /** The definition with each combination of accepted pins: every form that {@link #same} takes as this definition. */
    public List<PracticeDefinition> acceptedForms(PracticeDefinition definition) {
        var scan = definition.scan();
        return acceptedPins(definition.reads())
                .flatMap(reads -> scan == null
                        ? Stream.of(with(definition, reads, null))
                        : acceptedPins(scan.reads()).map(scanReads -> with(definition, reads, scanReads)))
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
        return new CatalogPracticeDocument(document.kind(), document.groupSlug(), comparable(document.definition()));
    }

    private PracticeDefinition keepingPins(
            PracticeDefinition current, PracticeDefinition requested, UnaryOperator<PracticeReads> changed) {
        var scan = requested.scan();
        var currentScan = current.scan();
        return with(
                requested,
                kept(current.reads(), requested.reads(), changed),
                scan == null ? null : kept(currentScan == null ? null : currentScan.reads(), scan.reads(), changed));
    }

    private PracticeReads kept(
            @Nullable PracticeReads current, PracticeReads requested, UnaryOperator<PracticeReads> changed) {
        return current != null
                        && current.sources().equals(requested.sources())
                        && accepts(current)
                        && accepts(requested)
                ? current
                : changed.apply(requested);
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

    private static PracticeDefinition withPins(PracticeDefinition definition, UnaryOperator<PracticeReads> pin) {
        var scan = definition.scan();
        return with(definition, pin.apply(definition.reads()), scan == null ? null : pin.apply(scan.reads()));
    }

    private static PracticeDefinition with(
            PracticeDefinition definition, PracticeReads reads, @Nullable PracticeReads scanReads) {
        var scan = definition.scan();
        return new PracticeDefinition(
                definition.name(),
                definition.reviewOn(),
                definition.appliesWhen(),
                definition.about(),
                reads,
                definition.reviewedBy(),
                definition.criteria(),
                definition.script(),
                scan == null || scanReads == null
                        ? null
                        : new ScanDefinition(
                                scan.itemKind(), scan.include(), scan.exclude(), scan.context(), scanReads),
                definition.lineNotes(),
                definition.guidance(),
                definition.questions());
    }
}
