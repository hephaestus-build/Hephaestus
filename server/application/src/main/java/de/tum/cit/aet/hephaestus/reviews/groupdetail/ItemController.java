package de.tum.cit.aet.hephaestus.reviews.groupdetail;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimited;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.OffsetPageDTO;
import de.tum.cit.aet.hephaestus.reviews.profile.OwnReviewFilter;
import de.tum.cit.aet.hephaestus.reviews.profile.PracticeProfileReviewService;
import de.tum.cit.aet.hephaestus.reviews.profile.dto.OwnWorkFeedbackLinkDTO;
import de.tum.cit.aet.hephaestus.reviews.profile.dto.ProfileReviewDTO;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ItemFactDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ItemFactsDTO;
import de.tum.cit.aet.hephaestus.reviews.trace.ItemTraceQueryService;
import de.tum.cit.aet.hephaestus.work.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/practices/items")
@RequiredArgsConstructor
public class ItemController {
    private final ProductItemDirectoryQuery directory;
    private final ProductItemQuery items;
    private final ItemTraceQueryService trace;
    private final PracticeProfileReviewService reviews;

    @GetMapping
    @RequireAtLeastWorkspaceAdmin
    @Operation(operationId = "listReviewItems", summary = "List items in the workspace")
    public OffsetPageDTO<ItemRefDTO> list(
            WorkspaceContext ws,
            @RequestParam(required = false) @Nullable String itemKind,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size) {
        return OffsetPageDTO.from(directory.list(ws.id(), itemKind, PageRequest.of(page, size)));
    }

    // The facts of a repository or a file come from a fetch of the repository.
    @RateLimited(RateLimit.PROVIDER_CALL)
    @GetMapping("/{itemId}/facts")
    @RequireAtLeastWorkspaceAdmin
    @Operation(operationId = "getItemFacts", summary = "Get current facts about an item")
    public ItemFactsDTO facts(WorkspaceContext ws, @PathVariable long itemId) {
        // Before the provider read: a team's item reads as unknown here (ADR 0167 decision 3).
        trace.requireItem(ws.id(), itemId);
        var item = items.require(ws.id(), itemId);
        Map<String, String> state;
        try {
            state = items.currentState(item);
        } catch (ItemCaptureException unavailable) {
            return switch (unavailable.code()) {
                case ITEM_REMOVED, ITEM_NOT_VISIBLE, CONSENT_WITHHELD -> {
                    var gone = new EntityNotFoundException("Item", Long.toString(itemId));
                    gone.initCause(unavailable);
                    throw gone;
                }
                // Retained items can lack the provider revision needed to establish current facts.
                case VERSION_UNAVAILABLE, SOURCE_NOT_READY ->
                    new ItemFactsDTO(trace.requireItem(ws.id(), itemId), List.of());
                default -> throw unavailable;
            };
        }
        return new ItemFactsDTO(
                trace.requireItem(ws.id(), itemId),
                state.entrySet().stream()
                        .sorted(Map.Entry.comparingByKey())
                        .map(e -> new ItemFactDTO(e.getKey(), e.getValue(), null))
                        .toList());
    }

    @GetMapping("/own-feedback-links")
    @PreAuthorize("@workspaceSecure.isMember()")
    @Operation(operationId = "getOwnWorkFeedbackLinks", summary = "Find your feedback on the listed work")
    public List<OwnWorkFeedbackLinkDTO> feedbackLinks(
            WorkspaceContext workspace, @RequestParam @Size(max = 250) Set<@Positive Long> workId) {
        return reviews.feedbackLinks(workspace, workId);
    }

    @GetMapping("/{itemId}/reviews")
    @PreAuthorize("@workspaceSecure.isMember()")
    @Operation(operationId = "listOwnItemReviews", summary = "List your reviews of an item")
    public OffsetPageDTO<ProfileReviewDTO> reviews(
            WorkspaceContext ws,
            @PathVariable long itemId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return OffsetPageDTO.from(reviews.list(
                ws, new OwnReviewFilter(null, itemId, null, null, null, false), PageRequest.of(page, size)));
    }
}
