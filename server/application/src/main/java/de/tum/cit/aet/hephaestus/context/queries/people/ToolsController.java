package de.tum.cit.aet.hephaestus.context.queries.people;

import de.tum.cit.aet.hephaestus.accounts.account.principal.CurrentAccount;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.WorkspaceAccessService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;

@WorkspaceScopedController
@TeamOnly
@PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
@RequiredArgsConstructor
@Tag(name = "Tools", description = "The tools of a workspace in their own words")
public class ToolsController {
    private final WorkPlaces places;
    private final WorkspaceAccessService access;

    @GetMapping("/tools")
    @PreAuthorize("@workspaceSecure.isMember()")
    @Operation(
            operationId = "listTools",
            summary = "List the tools that you can see, with each tool's words for its structure, roles and activities",
            description =
                    "An instance admin who is not a member of the workspace gets every tool that Hephaestus knows,"
                            + " and not which of them the workspace uses.")
    public List<ToolDTO> listTools(WorkspaceContext workspace) {
        return access.isMemberWithoutElevation()
                ? places.tools(workspace.id(), CurrentAccount.requireId())
                : places.vocabulary();
    }
}
