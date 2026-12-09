package de.tum.cit.aet.hephaestus.practices.review;

import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.profile.OwnReviewFilter;
import de.tum.cit.aet.hephaestus.practices.profile.PracticeProfileReviewService;
import de.tum.cit.aet.hephaestus.practices.review.dto.ReviewContextDTO;
import de.tum.cit.aet.hephaestus.practices.review.dto.WorkInWorkspaceDTO;
import de.tum.cit.aet.hephaestus.practices.review.dto.WorkInWorkspaceDTO.WorkspaceRefDTO;
import de.tum.cit.aet.hephaestus.practices.trace.OwnItemTraceQueryService;
import de.tum.cit.aet.hephaestus.practices.trace.dto.OwnItemTraceDTO;
import de.tum.cit.aet.hephaestus.workspace.context.WorkspaceContext;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

/**
 * Whether one workspace knows a piece of work, and where the signed-in member's latest own review of it stands,
 * through the services that the workspace's own routes call: {@code resolveReviewContext},
 * {@code listOwnItemReviews} and {@code getOwnItemTrace}. It adds no query of its own, so the visibility rules of
 * those routes apply unchanged.
 *
 * <p>A separate bean so that method security runs: the caller binds the workspace's context first, as the workspace
 * filter does, and {@code isMember} then judges it exactly as it judges a workspace route.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class OwnWorkInWorkspace {

    private static final Logger log = LoggerFactory.getLogger(OwnWorkInWorkspace.class);

    private final ReviewContextService contexts;
    private final PracticeProfileReviewService reviews;
    private final OwnItemTraceQueryService traces;

    /**
     * Empty only when the workspace has no reviewed work at the address. A failure to find that out propagates,
     * because it says nothing about the work. A failure to read the trace keeps the work and says that the review
     * status is unavailable.
     */
    @PreAuthorize("@workspaceSecure.isMember()")
    public Optional<WorkInWorkspaceDTO> read(WorkspaceContext workspace, String url) {
        ReviewContextDTO context;
        try {
            context = contexts.resolve(workspace.id(), url);
        } catch (EntityNotFoundException noWork) {
            return Optional.empty();
        }
        var item = context.item();
        if (item == null) {
            return Optional.empty();
        }
        try {
            var trace = latestTrace(workspace, Long.parseLong(item.id()));
            return Optional.of(new WorkInWorkspaceDTO(ref(workspace), context, trace, false));
        } catch (RuntimeException failure) {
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

    private @Nullable OwnItemTraceDTO latestTrace(WorkspaceContext workspace, long itemId) {
        var latest = reviews
                .list(workspace, new OwnReviewFilter(null, itemId, null, null, null, false), PageRequest.of(0, 1))
                .stream()
                .findFirst();
        if (latest.isEmpty()) {
            return null;
        }
        try {
            return traces.own(workspace.id(), itemId, latest.get().review().id());
        } catch (EntityNotFoundException gone) {
            // The review is no longer one the reader may see; that says nothing about their other reviews.
            return null;
        }
    }
}
