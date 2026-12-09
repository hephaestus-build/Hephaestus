package de.tum.cit.aet.hephaestus.practices.feedback;

import de.tum.cit.aet.hephaestus.core.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.feedback.dto.FeedbackFlagReaderDTO;
import de.tum.cit.aet.hephaestus.practices.feedback.dto.FeedbackFlagRequestDTO;
import de.tum.cit.aet.hephaestus.practices.feedback.dto.OwnFeedbackFlagDTO;
import de.tum.cit.aet.hephaestus.practices.feedback.dto.OwnFeedbackFlagStateDTO;
import de.tum.cit.aet.hephaestus.workspace.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspace.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspace.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;

@WorkspaceScopedController
@TeamOnly
@PreAuthorize("@workspaceSecure.isMember()")
@RequestMapping("/practices/feedback/{feedbackId}/flag")
@RequiredArgsConstructor
@ConditionalOnServerRole
public class FeedbackFlagController {
    private final FeedbackFlagService flags;

    @GetMapping("/readers")
    @Operation(operationId = "listOwnFeedbackFlagReaders", summary = "Preview who can read a new feedback flag")
    @ApiResponse(
            responseCode = "200",
            description = "Current flag readers returned",
            content = @Content(array = @ArraySchema(schema = @Schema(implementation = FeedbackFlagReaderDTO.class))))
    @ApiResponse(
            responseCode = "404",
            description = "Delivered feedback not found for the current recipient",
            content = @Content)
    @ApiResponse(
            responseCode = "409",
            description = "The feedback was withdrawn, edited, or replaced",
            content = @Content)
    public List<FeedbackFlagReaderDTO> readers(WorkspaceContext ws, @PathVariable UUID feedbackId) {
        return flags.readers(ws.id(), feedbackId);
    }

    @GetMapping
    @Operation(operationId = "getOwnFeedbackFlag", summary = "Get the current flag on delivered feedback")
    @ApiResponse(
            responseCode = "200",
            description = "Current flag state returned",
            content = @Content(schema = @Schema(implementation = OwnFeedbackFlagStateDTO.class)))
    @ApiResponse(
            responseCode = "404",
            description = "Delivered feedback not found for the current recipient",
            content = @Content)
    public OwnFeedbackFlagStateDTO current(WorkspaceContext ws, @PathVariable UUID feedbackId) {
        return flags.current(ws.id(), feedbackId);
    }

    @PutMapping
    @Operation(operationId = "sendOwnFeedbackFlag", summary = "Send a feedback flag to the previewed readers")
    @ApiResponse(responseCode = "200", description = "Flag sent")
    @ApiResponse(responseCode = "400", description = "Invalid flag", content = @Content)
    @ApiResponse(
            responseCode = "404",
            description = "Delivered feedback not found for the current recipient",
            content = @Content)
    @ApiResponse(
            responseCode = "409",
            description =
                    "Readers changed, no readers, an active flag exists, or feedback was withdrawn, edited, or replaced",
            content = @Content)
    public OwnFeedbackFlagDTO send(
            WorkspaceContext ws, @PathVariable UUID feedbackId, @Valid @RequestBody FeedbackFlagRequestDTO request) {
        return flags.send(ws.id(), feedbackId, request);
    }

    @RecentSignInExempt(reason = "takes back the developer's own flag, which they can send again")
    @DeleteMapping
    @Operation(operationId = "withdrawOwnFeedbackFlag", summary = "Withdraw a feedback flag and clear its note")
    @ApiResponse(responseCode = "204", description = "Flag withdrawn or there was no active flag")
    @ApiResponse(
            responseCode = "404",
            description = "Delivered feedback not found for the current recipient",
            content = @Content)
    public ResponseEntity<Void> withdraw(WorkspaceContext ws, @PathVariable UUID feedbackId) {
        flags.withdraw(ws.id(), feedbackId);
        return ResponseEntity.noContent().build();
    }
}
