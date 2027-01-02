package de.tum.cit.aet.hephaestus.mentoring.conversations.review;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.DeliveredWorkFeedbackDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

/** Membership permits the lookup; verified account identities alone determine whose feedback is returned. */
@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/practices/feedback/on-work")
@Tag(name = "Practice feedback", description = "The authenticated developer's feedback")
@RequiredArgsConstructor
@Validated
public class DeliveredWorkFeedbackController {
    private final DeliveredWorkFeedbackService feedback;

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping
    @PreAuthorize("@workspaceSecure.isMember()")
    @Operation(
            operationId = "getOwnDeliveredWorkFeedback",
            summary = "Your feedback comments on this work",
            description = "Up to 50 Findings with confirmed comments that Hephaestus can still read on this work,"
                    + " newest first. The response omits comment text and personal conversations.")
    public ResponseEntity<DeliveredWorkFeedbackDTO> getOwnDeliveredWorkFeedback(
            WorkspaceContext workspaceContext, @RequestParam @Size(max = 2048) String url) {
        return ResponseEntity.ok(feedback.get(workspaceContext.id(), url));
    }
}
