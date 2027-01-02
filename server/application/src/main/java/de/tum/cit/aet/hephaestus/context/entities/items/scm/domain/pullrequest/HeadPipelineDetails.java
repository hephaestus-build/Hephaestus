package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import org.jspecify.annotations.Nullable;

public record HeadPipelineDetails(
        String sha,
        String path,
        List<Job> jobs,
        boolean complete,
        @Nullable Report testReport) {
    public HeadPipelineDetails {
        // Two pages can overlap when a job starts between the reads. The overlap can hide another job.
        var ids = new HashSet<Long>();
        var distinct = jobs.stream().filter(job -> ids.add(job.id())).toList();
        complete &= distinct.size() == jobs.size();
        jobs = distinct;
    }

    public record Counts(int total, int passed, int failed, int skipped, int errors) {}

    public record Suite(String name, Counts counts) {}

    public record Report(Counts counts, boolean partial, List<Suite> suites) {
        public Report {
            suites = List.copyOf(suites);
        }
    }

    /** @param path the page of the job, without the server */
    public record Job(
            long id,
            String name,
            @Nullable String stage,
            String status,
            @Nullable Instant startedAt,
            @Nullable Instant finishedAt,
            String path) {

        /** The page of a job is beside the page of its pipeline. */
        public static String path(String pipelinePath, long id) {
            return pipelinePath.substring(0, pipelinePath.lastIndexOf("/pipelines/")) + "/jobs/" + id;
        }
    }
}
