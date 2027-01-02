package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.OwnItemFeedbackDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CurrentDeveloperLookup;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;

@WorkspaceScopedController
@TeamOnly
@PreAuthorize("@workspaceSecure.isMember()")
@RequestMapping("/practices/items/{itemId}/feedback")
@Tag(name = "Practice feedback", description = "The authenticated developer's feedback")
@RequiredArgsConstructor
@ConditionalOnServerRole
public class OwnItemFeedbackController {
    private final CheckFeedbackQuery feedback;
    private final CurrentDeveloperLookup developer;

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping
    @Operation(
            operationId = "listOwnItemFeedback",
            summary = "List the feedback that reached you about one item, the newest first",
            description = "Admins also see only their own feedback here. An item that you cannot open has none.")
    public ResponseEntity<List<OwnItemFeedbackDTO>> list(WorkspaceContext workspace, @PathVariable long itemId) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(feedback.ownOnItem(workspace.id(), developer.currentDeveloperIdElseThrow(), itemId));
    }
}
