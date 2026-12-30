package de.tum.cit.aet.hephaestus.work.people;

import de.tum.cit.aet.hephaestus.accounts.auth.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

@WorkspaceScopedController
@TeamOnly
@RequestMapping("/people")
@RequiredArgsConstructor
class WorkspaceDirectoryController {
    private final WorkspaceDirectoryService directory;

    @GetMapping
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    @Operation(
            operationId = "getWorkspaceDirectory",
            summary = "List visible people, their memberships in connected tools and their open work")
    public WorkspaceDirectoryDTO getWorkspaceDirectory(WorkspaceContext context) {
        return directory.read(context.id(), CurrentAccount.requireId());
    }
}
