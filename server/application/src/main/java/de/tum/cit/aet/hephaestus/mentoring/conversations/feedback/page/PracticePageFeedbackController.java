package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page.dto.PracticePageCardDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

@WorkspaceScopedController
@TeamOnly
@PreAuthorize("@workspaceSecure.isMember()")
@RequestMapping("/practices/feedback/practice-page")
@RequiredArgsConstructor
@ConditionalOnServerRole
public class PracticePageFeedbackController {

    private final PracticePageFeedbackService feedback;

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping
    @Operation(operationId = "getOwnPracticePageFeedback", summary = "Read your practice feedback")
    public List<PracticePageCardDTO> getOwnPracticePageFeedback(WorkspaceContext workspace) {
        return feedback.getOwnPracticePageFeedback(workspace.id());
    }
}
