package de.tum.cit.aet.hephaestus.reviews.handler;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.practices.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** Stages only the pinned definitions assigned to this job. */
@Component
public class PracticeCatalogInjector {
    private final ObjectMapper mapper;

    public PracticeCatalogInjector(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    public void inject(Map<String, byte[]> files, List<ReviewAssignmentSnapshot> assignments) {
        var index = new ArrayList<PracticeIndexEntry>();
        for (var assignment : assignments) {
            var practice = assignment.practice();
            var definition = practice.definition();
            var reads = practice.reads();
            index.add(new PracticeIndexEntry(
                    assignment.practiceSlug(),
                    definition.name(),
                    Long.toString(practice.practiceId()),
                    Long.toString(practice.practiceVersionId()),
                    reads.stream().map(read -> read.source().value()).toList(),
                    reads.stream()
                            .filter(read -> read.need() == ReadNeed.COMPLETE)
                            .map(read -> read.source().value())
                            .toList(),
                    practice.limits(),
                    practice.whyItMatters()));
            files.put(
                    SandboxLayout.PRACTICES_PREFIX + assignment.practiceSlug() + ".md",
                    definition.criteria().getBytes(StandardCharsets.UTF_8));
        }
        files.put(SandboxLayout.PRACTICES_PREFIX + "index.json", mapper.writeValueAsBytes(index));
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private record PracticeIndexEntry(
            String slug,
            String name,
            String practiceId,
            String versionId,
            List<String> readsSources,
            List<String> exhaustiveSources,
            List<String> knownLimitations,
            @Nullable String whyItMatters) {}
}
