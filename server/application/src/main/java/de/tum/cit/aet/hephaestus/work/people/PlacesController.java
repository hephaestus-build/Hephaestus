package de.tum.cit.aet.hephaestus.work.people;

import de.tum.cit.aet.hephaestus.accounts.auth.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.workspaces.authorization.WorkspaceAccessService;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

@WorkspaceScopedController
@TeamOnly
@PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
@RequiredArgsConstructor
@Tag(name = "Places", description = "Connected tools of a workspace and their places")
public class PlacesController {
    private final WorkPlaces places;
    private final WorkspaceAccessService access;

    @GetMapping("/tools")
    @PreAuthorize("@workspaceSecure.isMember()")
    @Operation(
            operationId = "listTools",
            summary = "List the tools that you can see, with each tool's words for places, roles and activities",
            description =
                    "An instance admin who is not a member of the workspace gets every tool that Hephaestus knows,"
                            + " and not which of them the workspace uses.")
    public List<ToolDTO> listTools(WorkspaceContext workspace) {
        return access.isMemberWithoutElevation()
                ? places.tools(workspace.id(), CurrentAccount.requireId())
                : places.vocabulary();
    }

    @GetMapping("/places")
    @Operation(operationId = "listPlaces", summary = "List the places that you can see")
    public List<WorkPlaceDTO> listPlaces(
            WorkspaceContext workspace,
            @RequestParam(required = false) @Nullable String tool,
            @RequestParam(required = false) @Nullable String kind,
            @RequestParam(required = false) @Nullable String parent,
            @RequestParam(required = false) @Nullable String q,
            @RequestParam(required = false) @Nullable String followed) {
        if (followed != null) throw new InvalidInputException("You cannot filter places by followed yet.");
        return places.list(workspace.id(), CurrentAccount.requireId(), tool, kind, parent, q);
    }

    @GetMapping("/places/{placeKey}")
    @Operation(operationId = "getPlace", summary = "Read one place that you can see")
    public WorkPlaceDTO getPlace(WorkspaceContext workspace, @PathVariable String placeKey) {
        return places.one(workspace.id(), CurrentAccount.requireId(), placeKey);
    }
}
