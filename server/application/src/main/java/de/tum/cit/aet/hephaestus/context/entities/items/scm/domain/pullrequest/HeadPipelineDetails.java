package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest;

import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

public record HeadPipelineDetails(
        String sha,
        String path,
        List<Job> jobs,
        boolean complete,
        @Nullable Report testReport) {
    public HeadPipelineDetails {
        jobs = List.copyOf(jobs);
    }

    public record Counts(int total, int passed, int failed, int skipped, int errors) {}

    public record Suite(String name, Counts counts) {}

    public record Report(Counts counts, boolean partial, List<Suite> suites) {
        public Report {
            suites = List.copyOf(suites);
        }
    }

    public record Job(
            String name,
            @Nullable String stage,
            String status,
            @Nullable Instant startedAt,
            @Nullable Instant finishedAt,
            @Nullable String path) {}
}
