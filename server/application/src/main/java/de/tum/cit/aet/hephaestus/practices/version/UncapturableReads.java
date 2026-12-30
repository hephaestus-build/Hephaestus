package de.tum.cit.aet.hephaestus.practices.version;

import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** An optional source also counts. Dropping it would change what the practice reviews. */
@NamedInterface(name = "version", propagate = false)
public record UncapturableReads(String currentContract, List<PracticeReadSource> sources) {
    public UncapturableReads {
        sources = List.copyOf(sources);
    }

    public static @Nullable UncapturableReads of(
            ClasspathSourceCatalogRegistry catalogs, PracticeReads reads, String itemKind) {
        var current = catalogs.current();
        var sources = reads.sources().stream()
                .filter(read -> current.source(read.source())
                        .filter(contract -> contract.appliesTo(itemKind))
                        .isEmpty())
                .toList();
        return sources.isEmpty()
                ? null
                : new UncapturableReads(current.version().value(), sources);
    }
}
