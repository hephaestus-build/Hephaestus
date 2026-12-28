package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.accounts.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.FeedbackResponseRequestDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.feedback.dto.FeedbackResponseDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackUsefulness;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;

/** One recipient-facing API for assessing and resolving delivered feedback. */
@WorkspaceScopedController
@TeamOnly
@PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
@RequestMapping("/practices/feedback")
@Tag(name = "Feedback Response", description = "Recipient responses to delivered practice feedback")
@RequiredArgsConstructor
@ConditionalOnServerRole
public class FeedbackResponseController {

    private final FeedbackResponseService responseService;

    @PutMapping("/{feedbackId}/response")
    @Operation(
            operationId = "replaceOwnFeedbackResponse",
            summary = "Replace the response to delivered feedback",
            description = "Sets the complete current response. Repeating the same request has no effect.")
    @ApiResponse(responseCode = "200", description = "Response replaced")
    @ApiResponse(
            responseCode = "400",
            description = "Invalid response",
            content = @Content(schema = @Schema(hidden = true)))
    @ApiResponse(
            responseCode = "404",
            description = "Delivered feedback not found for the current recipient",
            content = @Content(schema = @Schema(hidden = true)))
    @ApiResponse(
            responseCode = "409",
            description = "A workspace admin withdrew this feedback",
            content = @Content(schema = @Schema(hidden = true)))
    public ResponseEntity<FeedbackResponseDTO> replace(
            WorkspaceContext workspaceContext,
            @PathVariable UUID feedbackId,
            @Valid @RequestBody FeedbackResponseRequestDTO request) {
        return ResponseEntity.ok(responseService.replaceResponse(workspaceContext, feedbackId, request));
    }

    @GetMapping("/{feedbackId}/response")
    @Operation(operationId = "getOwnFeedbackResponse", summary = "Get the current feedback response")
    @ApiResponse(responseCode = "200", description = "Complete current response returned")
    @ApiResponse(
            responseCode = "404",
            description = "Delivered feedback not found for the current recipient",
            content = @Content(schema = @Schema(hidden = true)))
    public ResponseEntity<FeedbackResponseDTO> current(
            WorkspaceContext workspaceContext, @PathVariable UUID feedbackId) {
        return ResponseEntity.ok(responseService.getResponse(workspaceContext, feedbackId));
    }

    @RecentSignInExempt(reason = "takes back the developer's own answer, which they can give again")
    @DeleteMapping("/{feedbackId}/response")
    @Operation(operationId = "clearOwnFeedbackResponse", summary = "Clear the response to delivered feedback")
    @ApiResponse(responseCode = "200", description = "Complete cleared response returned")
    @ApiResponse(
            responseCode = "404",
            description = "Delivered feedback not found for the current recipient",
            content = @Content(schema = @Schema(hidden = true)))
    public ResponseEntity<FeedbackResponseDTO> delete(
            WorkspaceContext workspaceContext, @PathVariable UUID feedbackId) {
        return ResponseEntity.ok(responseService.deleteResponse(workspaceContext, feedbackId));
    }

    public record FeedbackAnswerRequestDTO(
            @NotNull @NonNull FeedbackResolution resolution,
            @Nullable @Size(max = 2000) String note) {}

    public record FeedbackRatingRequestDTO(
            @NotNull @NonNull FeedbackUsefulness usefulness,
            @Nullable @Size(max = 2000) String note) {}

    @PutMapping("/{feedbackId}/answer")
    @Operation(operationId = "answerOwnFeedback", summary = "Answer your feedback")
    public FeedbackResponseDTO answer(
            WorkspaceContext workspace,
            @PathVariable UUID feedbackId,
            @Valid @RequestBody FeedbackAnswerRequestDTO request) {
        return responseService.answer(workspace, feedbackId, request.resolution(), request.note());
    }

    @RecentSignInExempt(reason = "takes back the developer's own answer, which they can give again")
    @DeleteMapping("/{feedbackId}/answer/{answerId}")
    @Operation(operationId = "undoOwnFeedbackAnswer", summary = "Take back your answer to feedback")
    public FeedbackResponseDTO undo(
            WorkspaceContext workspace, @PathVariable UUID feedbackId, @PathVariable UUID answerId) {
        return responseService.undo(workspace, feedbackId, answerId);
    }

    @PutMapping("/{feedbackId}/rating")
    @Operation(operationId = "rateOwnFeedback", summary = "Rate your feedback")
    public FeedbackResponseDTO rate(
            WorkspaceContext workspace,
            @PathVariable UUID feedbackId,
            @Valid @RequestBody FeedbackRatingRequestDTO request) {
        return responseService.rate(workspace, feedbackId, request.usefulness(), request.note());
    }

    @RecentSignInExempt(reason = "takes back the developer's rating, which they can give again")
    @DeleteMapping("/{feedbackId}/rating")
    @Operation(operationId = "clearOwnFeedbackRating", summary = "Take back your rating of feedback")
    public FeedbackResponseDTO clearRating(WorkspaceContext workspace, @PathVariable UUID feedbackId) {
        return responseService.clearRating(workspace, feedbackId);
    }

    @PostMapping("/{feedbackId}/comment-removal")
    @Operation(operationId = "removeOwnFeedbackComment", summary = "Ask to remove the comment on your work")
    public ResponseEntity<Void> removeComment(WorkspaceContext workspace, @PathVariable UUID feedbackId) {
        responseService.removeComment(workspace, feedbackId);
        return ResponseEntity.noContent().build();
    }
}
