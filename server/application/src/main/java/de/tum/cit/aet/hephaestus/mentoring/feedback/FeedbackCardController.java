package de.tum.cit.aet.hephaestus.mentoring.feedback;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimited;
import de.tum.cit.aet.hephaestus.actions.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.mentoring.feedback.dto.FeedbackCardDTO;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.feedback.dto.OwnFeedbackCopyRefDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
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

    private final DeliveredFeedback delivered;
    private final CurrentDeveloperLookup currentDeveloper;

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping("/{feedbackId}/card")
    @Operation(
            operationId = "getFeedbackCard",
            summary = "Read the copy on the work of your practice feedback",
            description = "Shows the confirmed comment while you can still read it on the work.")
    @ApiResponse(responseCode = "200", description = "The card")
    @ApiResponse(
            responseCode = "404",
            description = "No practice feedback of yours with a copy on the work has this ID",
            content = @Content(schema = @Schema(hidden = true)))
    public ResponseEntity<FeedbackCardDTO> getFeedbackCard(WorkspaceContext workspace, @PathVariable UUID feedbackId) {
        long reader = currentDeveloper
                .currentDeveloperId()
                .orElseThrow(() -> new EntityNotFoundException("Feedback", feedbackId.toString()));
        var card = delivered.read(workspace.id(), reader).stream()
                .filter(row -> row.id().equals(feedbackId))
                .findFirst()
                .orElseThrow(() -> new EntityNotFoundException("Feedback", feedbackId.toString()));
        if (!card.onWork()) return ResponseEntity.ok(new FeedbackCardDTO.NoCopy(card.item()));
        var copyId = UUID.nameUUIDFromBytes((workspace.id() + "/"
                        + card.delivery().item() + "/" + card.delivery().receipt())
                .getBytes(StandardCharsets.UTF_8));
        var copy = new OwnFeedbackCopyRefDTO(copyId, FeedbackCopyKind.SUMMARY, null, card.at());
        var summary = card.check().summary();
        var problems = summary == null
                ? List.<FeedbackCardDTO.CardProblemDTO>of()
                : List.of(
                        new FeedbackCardDTO.CardProblemDTO(card.delivery().key().problem(), summary));
        return ResponseEntity.ok(new FeedbackCardDTO.Posted(card.item(), card.at(), List.of(copy), null, problems));
    }
}
