package de.tum.cit.aet.hephaestus.practices.version;

import de.tum.cit.aet.hephaestus.work.evidence.SourceContractVersion;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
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
