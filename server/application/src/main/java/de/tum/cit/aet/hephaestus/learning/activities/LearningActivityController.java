package de.tum.cit.aet.hephaestus.learning.activities;

import de.tum.cit.aet.hephaestus.learning.LearningKind;
import de.tum.cit.aet.hephaestus.learning.activities.dto.LearningActivityDTO;
import de.tum.cit.aet.hephaestus.learning.entry.LearningReads;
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

/** The activities of a workspace, for every member. */
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/learning")
@RequiredArgsConstructor
@ConditionalOnServerRole
public class LearningActivityController {
    private final LearningReads reads;

    @GetMapping("/activities")
    @PreAuthorize("@workspaceSecure.isMember()")
    @Operation(operationId = "listLearningActivities", summary = "List the activities in use, by their name")
    public List<LearningActivityDTO> list(WorkspaceContext ctx) {
        return reads.inUse(ctx, LearningKind.ACTIVITY, null).stream()
                .map(LearningActivityDTO::of)
                .toList();
    }
}
