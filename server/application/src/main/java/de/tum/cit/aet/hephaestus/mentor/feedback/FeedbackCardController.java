package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimited;
import de.tum.cit.aet.hephaestus.mentor.feedback.command.CardCommandRequest;
import de.tum.cit.aet.hephaestus.mentor.feedback.command.CardCommandService;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.CardCommandDTO;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.FeedbackCardDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;

/** The person's card of the copy on the work of their own practice-page feedback. */
@WorkspaceScopedController
@TeamOnly
@PreAuthorize("@workspaceSecure.isMember()")
@RequestMapping("/practices/feedback")
@Tag(name = "Feedback Card", description = "The copy on the work of your own practice feedback")
@RequiredArgsConstructor
@ConditionalOnServerRole
public class FeedbackCardController {

    private final FeedbackCardService cards;
    private final CardCommandService commands;

    @GetMapping("/{feedbackId}/card")
    @Operation(
            operationId = "getFeedbackCard",
            summary = "Read the copy on the work of your practice feedback",
            description = "Reads the state of the copy from stored rows. Reading it does not mark the feedback read.")
    @ApiResponse(responseCode = "200", description = "The card")
    @ApiResponse(
            responseCode = "404",
            description = "No practice feedback of yours with a copy on the work has this ID",
            content = @Content(schema = @Schema(hidden = true)))
    public ResponseEntity<FeedbackCardDTO> getFeedbackCard(WorkspaceContext workspace, @PathVariable UUID feedbackId) {
        return ResponseEntity.ok(cards.card(workspace.id(), feedbackId));
    }

    @RateLimited(RateLimit.START_WORK)
    @PostMapping("/{feedbackId}/card/commands")
    @Operation(
            operationId = "sendCardCommand",
            summary = "Confirm a command on the copy on the work of your practice feedback",
            description =
                    "Takes effect only if the card still has the revision that you checked. The same operation ID "
                            + "again returns the stored command.")
    @ApiResponse(responseCode = "202", description = "The command, open until its effect is done or refused")
    @ApiResponse(
            responseCode = "404",
            description = "No practice feedback of yours with a copy on the work has this ID, or the card has no "
                    + "such problem",
            content = @Content(schema = @Schema(hidden = true)))
    @ApiResponse(
            responseCode = "409",
            description = "The card refused the command, and nothing changed. The label names why",
            content = @Content(schema = @Schema(hidden = true)))
    public ResponseEntity<CardCommandDTO> sendCardCommand(
            WorkspaceContext workspace, @PathVariable UUID feedbackId, @Valid @RequestBody CardCommandRequest request) {
        return ResponseEntity.accepted().body(commands.send(workspace.id(), feedbackId, request));
    }

    @GetMapping("/{feedbackId}/card/commands/{operationId}")
    @Operation(operationId = "getCardCommand", summary = "Read a command that you confirmed on the card")
    @ApiResponse(responseCode = "200", description = "The command")
    @ApiResponse(
            responseCode = "404",
            description =
                    "No practice feedback of yours with a copy on the work has this ID, or it has no such command",
            content = @Content(schema = @Schema(hidden = true)))
    public ResponseEntity<CardCommandDTO> getCardCommand(
            WorkspaceContext workspace, @PathVariable UUID feedbackId, @PathVariable UUID operationId) {
        return ResponseEntity.ok(commands.command(workspace.id(), feedbackId, operationId));
    }
}
