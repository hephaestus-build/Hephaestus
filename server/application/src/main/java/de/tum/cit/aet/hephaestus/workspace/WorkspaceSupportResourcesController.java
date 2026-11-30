package de.tum.cit.aet.hephaestus.workspace;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspace.context.PersonalAllowed;
import de.tum.cit.aet.hephaestus.workspace.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspace.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.workspace.dto.SupportResourcesDTO;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

@WorkspaceScopedController
@PersonalAllowed
@ConditionalOnServerRole
@RequestMapping("/support-resources")
@RequiredArgsConstructor
public class WorkspaceSupportResourcesController {
    private final WorkspaceSupportResourcesService supportResources;

    @GetMapping
    @PreAuthorize("@workspaceSecure.isMember()")
    @Operation(
            operationId = "getWorkspaceSupportResources",
            summary = "Get the support resources that apply in a workspace")
    public SupportResourcesDTO get(WorkspaceContext context) {
        return supportResources.effective(context.id());
    }
}
