package de.tum.cit.aet.hephaestus.reviews.review.live;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewLiveQueryService.Reader;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewLiveQueryService.Route;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletResponse;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * One stream beside each read that shows a running review, with the permission of that read. An event says only that the
 * {@code live} part of the read is new. The streams are {@link Hidden}, because the generated clients cannot read a
 * stream; {@code ReviewLiveDTO} describes them.
 */
@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequiredArgsConstructor
@Hidden
public class ReviewEventsController {
    private static final String LAST_EVENT_ID = "Last-Event-ID";

    private final ReviewProgressHub hub;

    @GetMapping(path = "/practices/reviews/{reviewId}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @RequireAtLeastWorkspaceAdmin
    public SseEmitter reviewEvents(
            WorkspaceContext workspace,
            @PathVariable UUID reviewId,
            @RequestParam(required = false) @Nullable String after,
            @RequestHeader(name = LAST_EVENT_ID, required = false) @Nullable String lastEventId,
            HttpServletResponse response) {
        return open(Route.STAFF, workspace, reviewId, null, after, lastEventId, response);
    }

    @GetMapping(path = "/reviews/{reviewId}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    public SseEmitter teamReviewEvents(
            WorkspaceContext workspace,
            @PathVariable UUID reviewId,
            @RequestParam(required = false) @Nullable String after,
            @RequestHeader(name = LAST_EVENT_ID, required = false) @Nullable String lastEventId,
            HttpServletResponse response) {
        return open(Route.TEAM, workspace, reviewId, null, after, lastEventId, response);
    }

    @GetMapping(path = "/practices/items/{itemId}/own-trace/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @PreAuthorize("@workspaceSecure.isMember()")
    public SseEmitter ownItemTraceEvents(
            WorkspaceContext workspace,
            @PathVariable long itemId,
            @RequestParam UUID reviewId,
            @RequestParam(required = false) @Nullable String after,
            @RequestHeader(name = LAST_EVENT_ID, required = false) @Nullable String lastEventId,
            HttpServletResponse response) {
        return open(Route.OWN, workspace, reviewId, itemId, after, lastEventId, response);
    }

    /** The browser sends the last event's id when it opens the stream again, and still the address it started with. */
    private SseEmitter open(
            Route route,
            WorkspaceContext workspace,
            UUID reviewId,
            @Nullable Long itemId,
            @Nullable String after,
            @Nullable String lastEventId,
            HttpServletResponse response) {
        long account = SecurityUtils.getCurrentAccountId().orElseThrow();
        var stream = hub.subscribe(
                new Reader(route, workspace.id(), reviewId, itemId, account),
                lastEventId == null ? after : lastEventId);
        response.setHeader("Cache-Control", "no-cache");
        response.setHeader("X-Accel-Buffering", "no");
        return stream;
    }
}
