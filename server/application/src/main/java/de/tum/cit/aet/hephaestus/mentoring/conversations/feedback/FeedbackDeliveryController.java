package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.FeedbackDeliveriesDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.SettleFeedbackSendRequestDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;

/** What Hephaestus says on a piece of work, for its author and for the admins of the workspace. */
@WorkspaceScopedController
@TeamOnly
@PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
@RequestMapping("/practices/items/{itemId}/feedback-deliveries")
@Tag(name = "Feedback deliveries", description = "What Hephaestus says on a piece of work")
@RequiredArgsConstructor
@ConditionalOnServerRole
class FeedbackDeliveryController {
    private final FeedbackDeliveries plans;

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping
    @Operation(
            operationId = "getFeedbackDeliveries",
            summary = "Read what Hephaestus says on a piece of work",
            description =
                    "What is planned, sent or left out on the work itself. What a personal session tells a person in private is"
                            + " not part of it.")
    @ApiResponse(responseCode = "200", description = "The feedback on the work")
    @ApiResponse(
            responseCode = "403",
            description = "You are neither the author of the work nor an admin of the workspace",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no such work",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    FeedbackDeliveriesDTO getFeedbackDeliveries(WorkspaceContext workspace, @PathVariable long itemId) {
        return plans.read(workspace.id(), itemId, PersonAct.fromPrincipal().requireSelf());
    }

    @PutMapping("/sends/{sendKey}/posted")
    @RecentSignInExempt(reason = "The author says what they saw on their own work; an admin proves their passkey")
    @Operation(
            operationId = "settleFeedbackSend",
            summary = "Say whether an unconfirmed comment is on the work",
            description =
                    "Hephaestus never repeats a comment that it could not confirm. Your answer ends the wait. The first"
                            + " answer stays.")
    @ApiResponse(responseCode = "200", description = "The feedback after your answer")
    @ApiResponse(
            responseCode = "403",
            description = "You are neither the author of the work nor an admin of the workspace",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no such work, or the work has no such comment",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    FeedbackDeliveriesDTO settleFeedbackSend(
            WorkspaceContext workspace,
            @PathVariable long itemId,
            @PathVariable String sendKey,
            @Valid @RequestBody SettleFeedbackSendRequestDTO request) {
        return plans.settle(
                workspace.id(), itemId, sendKey, PersonAct.fromPrincipal().requireSelf(), request.posted());
    }

    @PutMapping("/sends/{sendKey}/removal")
    @RecentSignInExempt(reason = "The author has a comment on their own work removed")
    @Operation(
            operationId = "removeFeedbackComment",
            summary = "Have a comment on your work removed",
            description =
                    "Hephaestus removes the whole comment, also when it says more than one thing. The removal waits while"
                            + " Hephaestus sends nothing. Nobody can bring the comment back. A repeated request changes"
                            + " nothing, except that it tries a failed removal again.")
    @ApiResponse(responseCode = "200", description = "The feedback after your request")
    @ApiResponse(
            responseCode = "403",
            description = "You are not the author of the work",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no such work, or the work has no such comment",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "Hephaestus is changing the comment, or it cannot remove it",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    FeedbackDeliveriesDTO removeFeedbackComment(
            WorkspaceContext workspace, @PathVariable long itemId, @PathVariable String sendKey) {
        return plans.remove(
                workspace.id(), itemId, sendKey, PersonAct.fromPrincipal().requireSelf());
    }
}
