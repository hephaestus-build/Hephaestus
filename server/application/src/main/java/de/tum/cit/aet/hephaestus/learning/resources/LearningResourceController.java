package de.tum.cit.aet.hephaestus.learning.resources;

import de.tum.cit.aet.hephaestus.learning.LearningKind;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.learning.entry.LearningReads;
import de.tum.cit.aet.hephaestus.learning.resources.dto.LearningResourceDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

/** The resources of a workspace, for every member. */
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/learning")
@RequiredArgsConstructor
@ConditionalOnServerRole
public class LearningResourceController {
    private final LearningReads reads;

    @GetMapping("/resources")
    @PreAuthorize("@workspaceSecure.isMember()")
    @Operation(operationId = "listLearningResources", summary = "List the resources in use, by their name")
    public List<LearningResourceDTO> list(
            WorkspaceContext ctx, @RequestParam(required = false) @Nullable LearningType type) {
        return reads.inUse(ctx, LearningKind.RESOURCE, type).stream()
                .map(LearningResourceDTO::of)
                .toList();
    }
}
