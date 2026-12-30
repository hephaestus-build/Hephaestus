package de.tum.cit.aet.hephaestus.work.people;

import de.tum.cit.aet.hephaestus.accounts.auth.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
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
@Tag(name = "People", description = "People of a workspace and the places of its connected tools")
public class PeopleController {
    private final WorkPlaces places;
    private final PeopleService people;

    @GetMapping("/places")
    @Operation(
            operationId = "getWorkPlaces",
            summary = "List the places that you can see, with each tool's words for places, roles and activities")
    public PlacesDTO getWorkPlaces(WorkspaceContext workspace) {
        return places.list(workspace.id(), CurrentAccount.requireId());
    }

    @GetMapping("/people")
    @Operation(
            operationId = "listPeople",
            summary = "List members and accounts that no member linked, by name, with the memberships that you can see")
    public CursorPageDTO<PersonDTO> listPeople(
            WorkspaceContext workspace,
            @RequestParam(required = false) @Nullable String place,
            @RequestParam(required = false) @Nullable String q,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "50") int size) {
        return people.page(workspace.id(), CurrentAccount.requireId(), place, q, cursor, size);
    }

    @GetMapping("/people/{personKey}")
    @Operation(operationId = "getPerson", summary = "Read one person and the memberships that you can see")
    public PersonDTO getPerson(WorkspaceContext workspace, @PathVariable String personKey) {
        return people.one(workspace.id(), CurrentAccount.requireId(), personKey);
    }
}
