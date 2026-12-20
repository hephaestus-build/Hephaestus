package de.tum.cit.aet.hephaestus.reviews.practices.review;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.practices.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.WorkInWorkspaceDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.WorkInWorkspaceDTO.WorkspaceRefDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.trace.OwnItemTraceQueryService;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

/**
 * Whether one workspace knows a piece of work, and where the signed-in member's latest own review of it stands,
 * through the same review context and own trace checks as the workspace routes.
 *
 * <p>A separate bean so that method security runs: the caller binds the workspace's context first, as the workspace
 * filter does, and {@code isMember} then judges it exactly as it judges a workspace route.
 */
@Service
@ConditionalOnServerRole
public class OwnWorkInWorkspace {

    private static final Logger log = LoggerFactory.getLogger(OwnWorkInWorkspace.class);

    private final ReviewContextService contexts;
    private final OwnItemTraceQueryService traces;
    private final Counter traceFailures;

    OwnWorkInWorkspace(ReviewContextService contexts, OwnItemTraceQueryService traces, MeterRegistry meters) {
        this.contexts = contexts;
        this.traces = traces;
        // Registered at start, so that the first failure is an increase and not a new series.
        this.traceFailures = meters.counter(PracticeMetrics.WORK_LOOKUP_FAILURES, "part", "trace");
    }

    /**
     * Empty only when the workspace has no reviewed work at the address. A failure to find that out propagates,
     * because it says nothing about the work. A failure to read the trace keeps the work and says that the review
     * status is unavailable.
     */
    @PreAuthorize("@workspaceSecure.isMember()")
    public Optional<WorkInWorkspaceDTO> read(WorkspaceContext workspace, String url) {
        var found = contexts.find(workspace.id(), url);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        var context = found.get();
        var item = context.item();
        if (item == null) {
            return Optional.empty();
        }
        try {
            var trace = traces.latest(workspace.id(), Long.parseLong(item.id()));
            return Optional.of(new WorkInWorkspaceDTO(ref(workspace), context, trace, false));
        } catch (RuntimeException failure) {
            traceFailures.increment();
            log.atWarn()
                    .addKeyValue("event.name", "work.lookup.failed")
                    .addKeyValue("workspace.id", workspace.id())
                    .addKeyValue("work.lookup.part", "trace")
                    .addKeyValue("error.type", failure.getClass().getName())
                    .setCause(failure)
                    .log("Could not read the review status of a piece of work");
            return Optional.of(new WorkInWorkspaceDTO(ref(workspace), context, null, true));
        }
    }

    static WorkspaceRefDTO ref(WorkspaceContext workspace) {
        return new WorkspaceRefDTO(workspace.slug(), workspace.displayName());
    }
}
