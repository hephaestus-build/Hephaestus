package de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest;

import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

public record HeadPipelineDetails(String sha, String path, List<Job> jobs, boolean complete) {
    public HeadPipelineDetails {
        jobs = List.copyOf(jobs);
    }

    public record Job(
            String name,
            @Nullable String stage,
            String status,
            @Nullable Instant startedAt,
            @Nullable Instant finishedAt,
            @Nullable String path) {}
}
