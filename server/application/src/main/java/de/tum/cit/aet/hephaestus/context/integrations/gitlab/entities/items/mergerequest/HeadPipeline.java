package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.HeadPipelineDetails;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * The head pipeline of a merge request, as one read of GitLab stored it.
 *
 * @param sha the commit that it ran for, which can be an earlier one than the head
 * @param status null if the commit has no pipeline
 * @param details null if its jobs were not read
 */
public record HeadPipeline(
        String sha,
        @Nullable String status,
        @Nullable Instant observedAt,
        @Nullable HeadPipelineDetails details) {}
