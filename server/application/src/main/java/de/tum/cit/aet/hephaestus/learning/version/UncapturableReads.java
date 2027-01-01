package de.tum.cit.aet.hephaestus.learning.version;

import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.evidence.SourceContractVersion;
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
            ItemDescriptorRegistry descriptors, PracticeReads reads, String itemKind) {
        var available = descriptors.sourcesFor(itemKind);
        var sources = reads.sources().stream()
                .filter(read -> !available.contains(read.source()))
                .toList();
        return sources.isEmpty() ? null : new UncapturableReads(SourceContractVersion.VERSION, sources);
    }
}
