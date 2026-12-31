package de.tum.cit.aet.hephaestus.reviews.runtime;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.reviews.spi.PinnedPractice;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.SourceSections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** Which sections of the work a run has to read for a practice. */
@Component
@ConditionalOnServerRole
class RunSections {
    private final Map<SourceKind, String> sections;

    RunSections(List<SourceSections> declared) {
        this.sections = declared.stream()
                .flatMap(owner -> owner.sections().entrySet().stream())
                .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    String of(SourceKind source) {
        return sections.getOrDefault(source, "record");
    }

    List<String> required(PinnedPractice practice) {
        return practice.reads().stream()
                .filter(read -> read.need() != ReadNeed.OPTIONAL)
                .map(read -> of(read.source()))
                .distinct()
                .toList();
    }
}
