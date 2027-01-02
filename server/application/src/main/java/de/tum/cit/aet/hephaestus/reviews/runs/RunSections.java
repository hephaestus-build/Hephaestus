package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceSections;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestRejected;
import de.tum.cit.aet.hephaestus.reviews.review.TrialRefusal;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.PinnedPractice;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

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

    /** A required part must have an owner on this kind of work. Optional parts may be absent. */
    static List<PinnedPractice.Read> reads(ItemDescriptor item, JsonNode declared) {
        var reads = new ArrayList<PinnedPractice.Read>();
        for (var read : declared) {
            var name = read.required(read.has("partType") ? "partType" : "relation")
                    .asString();
            boolean required = read.required("required").asBoolean();
            var sources = Stream.concat(item.sections().entrySet().stream(), item.rest().entrySet().stream())
                    .filter(entry -> entry.getValue().equals(name))
                    .map(Map.Entry::getKey)
                    .distinct()
                    .toList();
            if (required && sources.isEmpty())
                throw ReviewRequestRejected.trialRefused(TrialRefusal.UNCAPTURABLE_READS);
            sources.forEach(source -> reads.add(new PinnedPractice.Read(source, name, required)));
        }
        return List.copyOf(reads);
    }

    List<String> required(PinnedPractice practice) {
        return practice.questions().reads().stream()
                .filter(PinnedPractice.Read::required)
                .map(PinnedPractice.Read::section)
                .distinct()
                .toList();
    }
}
