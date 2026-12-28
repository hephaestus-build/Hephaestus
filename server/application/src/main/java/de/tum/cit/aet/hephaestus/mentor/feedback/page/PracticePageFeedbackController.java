package de.tum.cit.aet.hephaestus.mentor.feedback.page;

import de.tum.cit.aet.hephaestus.mentor.feedback.page.dto.PracticePageCardDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.PositiveId;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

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
                    @Nullable
                    String practiceId) {
        return feedback.getOwnPracticePageFeedback(
                workspace.id(), practiceId == null ? null : PositiveId.parse(practiceId));
    }
}
