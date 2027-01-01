package de.tum.cit.aet.hephaestus.context.integrations.outline.queries.people;

import de.tum.cit.aet.hephaestus.context.integrations.outline.queries.people.OutlinePeopleAnswers.OutlineCollectionMemberDTO;
import de.tum.cit.aet.hephaestus.context.integrations.outline.queries.people.OutlinePeopleAnswers.OutlineGroupDTO;
import de.tum.cit.aet.hephaestus.context.integrations.outline.queries.people.OutlinePeopleAnswers.OutlineGroupMemberDTO;
import de.tum.cit.aet.hephaestus.context.integrations.outline.queries.people.OutlinePeopleAnswers.OutlineMembershipsDTO;
import de.tum.cit.aet.hephaestus.context.queries.people.ToolGroups.MemberQuery;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

@WorkspaceScopedController
@TeamOnly
@RequestMapping("/work/outline")
@PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
@RequiredArgsConstructor
@Tag(name = "Outline", description = "Collections and groups of Outline")
public class OutlinePeopleController {
    private final OutlinePeople outline;

    @GetMapping("/collections/{id}/members")
    @Operation(
            operationId = "listOutlineCollectionMembers",
            summary = "List the people who can open a collection by name or through a group, by name",
            description = "It has only people who linked their Outline account to Hephaestus, so it is not all of them"
                    + " and it has no total. Somebody who can open the collection only because everybody can is not in"
                    + " it. Refused with 403 if Hephaestus does not know who can open the collection.")
    public CursorPageDTO<OutlineCollectionMemberDTO> listOutlineCollectionMembers(
            WorkspaceContext workspace,
            @PathVariable String id,
            @RequestParam(required = false) @Nullable String q,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "50") int size) {
        return outline.collectionMembers(workspace.id(), id, new MemberQuery(q, null, cursor, size));
    }

    @GetMapping("/groups")
    @Operation(
            operationId = "listOutlineGroups",
            summary = "List the groups that give access to a collection that you can open")
    public List<OutlineGroupDTO> listOutlineGroups(WorkspaceContext workspace) {
        return outline.groups(workspace.id());
    }

    @GetMapping("/groups/{id}/members")
    @Operation(
            operationId = "listOutlineGroupMembers",
            summary = "List the people in a group, by name",
            description = "It has only people who linked their Outline account to Hephaestus, so it is not all of them"
                    + " and it has no total.")
    public CursorPageDTO<OutlineGroupMemberDTO> listOutlineGroupMembers(
            WorkspaceContext workspace,
            @PathVariable String id,
            @RequestParam(required = false) @Nullable String q,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "50") int size) {
        return outline.groupMembers(workspace.id(), id, new MemberQuery(q, null, cursor, size));
    }

    @GetMapping("/memberships")
    @Operation(
            operationId = "listOutlineMemberships",
            summary = "List where people are on Outline, one entry for each of their accounts",
            description = "Takes 1 to 50 keys of people, and me for yourself. Somebody whom you cannot see, or who did"
                    + " not link an account on Outline, has no entry.")
    public List<OutlineMembershipsDTO> listOutlineMemberships(
            WorkspaceContext workspace, @RequestParam List<String> person) {
        return outline.memberships(workspace.id(), person);
    }
}
