package de.tum.cit.aet.hephaestus.practices.review;

import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.core.web.OffsetPageDTO;
import de.tum.cit.aet.hephaestus.practices.profile.OwnReviewFilter;
import de.tum.cit.aet.hephaestus.practices.profile.PracticeProfileReviewService;
import de.tum.cit.aet.hephaestus.practices.result.ResultFeedQuery;
import de.tum.cit.aet.hephaestus.practices.result.ResultQueryService;
import de.tum.cit.aet.hephaestus.practices.review.dto.WorkInWorkspaceDTO;
import de.tum.cit.aet.hephaestus.practices.review.dto.WorkInWorkspaceDTO.WorkspaceRefDTO;
import de.tum.cit.aet.hephaestus.practices.spi.ResultSort;
import de.tum.cit.aet.hephaestus.practices.trace.OwnItemTraceQueryService;
import de.tum.cit.aet.hephaestus.practices.trace.dto.OwnItemTraceDTO;
import de.tum.cit.aet.hephaestus.workspace.context.WorkspaceContext;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

/**
 * What one workspace says about a piece of work to the signed-in member, through the services that the workspace's
 * own routes call: {@code resolveReviewContext}, {@code listOwnItemReviews}, {@code getOwnItemTrace},
 * {@code getOwnDeliveredWorkFeedback} and {@code listOwnResults}. It adds no query of its own, so the visibility rules
 * of those routes, including withheld feedback, apply unchanged.
 *
 * <p>A separate bean so that method security runs: the caller binds the workspace's context first, as the workspace
 * filter does, and {@code isMember} then judges it exactly as it judges a workspace route.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class OwnWorkInWorkspace {

    /** What the extension's report lists: the first page of own results that a person can read. */
    static final int RESULT_PAGE_SIZE = 25;

    private final ReviewContextService contexts;
    private final PracticeProfileReviewService reviews;
    private final OwnItemTraceQueryService traces;
    private final DeliveredWorkFeedbackService feedback;
    private final ResultQueryService results;

    /** Fails with {@link EntityNotFoundException} when the workspace has no reviewed work here: its route's 404. */
    @PreAuthorize("@workspaceSecure.isMember()")
    public WorkInWorkspaceDTO read(WorkspaceContext workspace, String url) {
        long workspaceId = workspace.id();
        var context = contexts.resolve(workspaceId, url);
        var item = context.item();
        if (item == null) {
            throw new EntityNotFoundException("Work", url);
        }
        long itemId = Long.parseLong(item.id());
        return new WorkInWorkspaceDTO(
                new WorkspaceRefDTO(workspace.slug(), workspace.displayName()),
                context,
                latestTrace(workspace, itemId),
                feedback.get(workspaceId, url),
                OffsetPageDTO.from(results.listOwnResults(
                        workspaceId,
                        new ResultFeedQuery(null, null, null, null, itemId, null, true, ResultSort.ACTIONABILITY),
                        PageRequest.of(0, RESULT_PAGE_SIZE))));
    }

    private @Nullable OwnItemTraceDTO latestTrace(WorkspaceContext workspace, long itemId) {
        var latest = reviews.list(
                        workspace, new OwnReviewFilter(null, itemId, null, null, null, false), PageRequest.of(0, 1))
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
