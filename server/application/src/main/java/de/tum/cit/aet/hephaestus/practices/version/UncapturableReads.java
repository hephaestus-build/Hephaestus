package de.tum.cit.aet.hephaestus.practices.version;

import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * The declared reads that the current source catalog cannot capture for an item kind: a pinned contract that is no
 * longer the current one, or a source the catalog does not offer for the kind. An optional read counts, because
 * dropping it would review the practice with less than its pinned definition.
 */
@NamedInterface(name = "version", propagate = false)
public record UncapturableReads(String contract, String currentContract, List<PracticeReadSource> sources) {
    public UncapturableReads {
        sources = List.copyOf(sources);
    }

    /**
     * Returns null when the catalog captures every declared read for the item kind under the definition's pin: the
     * current contract, or an earlier one while every read source is identical in both.
     */
    public static @Nullable UncapturableReads of(
            ClasspathSourceCatalogRegistry catalogs, PracticeReads reads, String itemKind) {
        var current = catalogs.current();
        var sources = reads.sources().stream()
                .filter(read -> current.source(read.source())
                        .filter(contract -> contract.appliesTo(itemKind))
                        .isEmpty())
                .toList();
        String currentContract = current.version().value();
        boolean pinAccepted = catalogs.acceptsPin(
                reads.contract(),
                reads.sources().stream().map(PracticeReadSource::source).toList());
        if (pinAccepted && sources.isEmpty()) return null;
        return new UncapturableReads(reads.contract(), currentContract, sources);
    }
}
