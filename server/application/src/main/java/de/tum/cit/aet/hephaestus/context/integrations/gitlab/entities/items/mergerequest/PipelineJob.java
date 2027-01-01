package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.HeadPipelineDetails;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** One job of the head pipeline. Its page is beside the page of the pipeline, so only the ID is stored. */
@Embeddable
record PipelineJob(
        @Column(name = "native_id", nullable = false) long nativeId,

        @Column(name = "name", nullable = false, columnDefinition = "TEXT")
        String name,

        @Column(name = "stage", columnDefinition = "TEXT") @Nullable
        String stage,

        @Column(name = "status", nullable = false) String status,

        @Column(name = "started_at") @Nullable Instant startedAt,
        @Column(name = "finished_at") @Nullable Instant finishedAt) {

    static PipelineJob of(HeadPipelineDetails.Job job) {
        return new PipelineJob(job.id(), job.name(), job.stage(), job.status(), job.startedAt(), job.finishedAt());
    }

    HeadPipelineDetails.Job job(String pipelinePath) {
        return new HeadPipelineDetails.Job(
                nativeId,
                name,
                stage,
                status,
                startedAt,
                finishedAt,
                HeadPipelineDetails.Job.path(pipelinePath, nativeId));
    }
}
