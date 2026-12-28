package de.tum.cit.aet.hephaestus.mentor.feedback.page;

import de.tum.cit.aet.hephaestus.mentor.feedback.page.dto.PracticePageCardDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;

@WorkspaceScopedController
@TeamOnly
@PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
@RequestMapping("/practices/feedback/practice-page")
@RequiredArgsConstructor
@ConditionalOnServerRole
public class PracticePageFeedbackController {

    private final PracticePageFeedbackService feedback;

    @GetMapping
    @Operation(operationId = "getOwnPracticePageFeedback", summary = "Read your practice feedback")
    public List<PracticePageCardDTO> getOwnPracticePageFeedback(
            WorkspaceContext workspace,
            @Parameter(schema = @Schema(type = "string", pattern = "^[1-9][0-9]*$", maxLength = 19))
                    @RequestParam(required = false)
                    @Min(1)
                    @Nullable
                    Long practiceId) {
        return feedback.getOwnPracticePageFeedback(workspace.id(), practiceId);
    }

    public record SeenFeedbackRequestDTO(
            @NonNull @Size(min = 1, max = 25) List<@NonNull UUID> ids) {}

    @PostMapping("/seen")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(operationId = "markOwnFeedbackSeen", summary = "Mark displayed feedback as seen")
    public void seen(WorkspaceContext workspace, @Valid @RequestBody SeenFeedbackRequestDTO request) {
        feedback.markSeen(workspace.id(), request.ids());
    }

    @PostMapping("/{feedbackId}/read")
    @Operation(operationId = "readOwnFeedbackCard", summary = "Open one card and record its first read")
    public PracticePageCardDTO read(WorkspaceContext workspace, @PathVariable UUID feedbackId) {
        return feedback.readCard(workspace.id(), feedbackId);
    }
}
