package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceSections;
import de.tum.cit.aet.hephaestus.learning.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.PinnedPractice;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

/** Which sections of the work a run has to read for a practice. */
@Component
@ConditionalOnServerRole
class RunSections {
    private final Map<SourceKind, String> sections;
    private final Map<SourceKind, String> rest;

    RunSections(List<SourceSections> declared) {
        this.sections = merge(declared, SourceSections::sections);
        this.rest = merge(declared, SourceSections::rest);
    }

    private static Map<SourceKind, String> merge(
            List<SourceSections> declared, Function<SourceSections, Map<SourceKind, String>> parts) {
        return declared.stream()
                .flatMap(owner -> parts.apply(owner).entrySet().stream())
                .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, Map.Entry::getValue, (a, b) -> {
                    if (!a.equals(b)) throw new IllegalStateException("Conflicting review sections");
                    return a;
                }));
    }

    private String of(SourceKind source) {
        return sections.getOrDefault(source, "record");
    }

    boolean holds(SourceKind source, String section) {
        return of(source).equals(section) || section.equals(rest.get(source));
    }

    /** The sections that a run has to read whole before {@link RunOutcomes#close} accepts what it says about the practice. */
    List<String> required(PinnedPractice practice) {
        return practice.reads().stream()
                .filter(read -> read.need() != ReadNeed.OPTIONAL)
                .flatMap(read -> Stream.concat(
                        Stream.of(of(read.source())),
                        read.need() == ReadNeed.COMPLETE ? Stream.ofNullable(rest.get(read.source())) : Stream.empty()))
                .distinct()
                .toList();
    }
}
