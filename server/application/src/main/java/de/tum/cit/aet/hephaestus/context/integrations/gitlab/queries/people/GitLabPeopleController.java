package de.tum.cit.aet.hephaestus.context.integrations.gitlab.queries.people;

import de.tum.cit.aet.hephaestus.context.integrations.gitlab.queries.people.GitLabPeopleAnswers.GitLabMemberDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.queries.people.GitLabPeopleAnswers.GitLabMembershipsDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.queries.people.GitLabPeopleAnswers.WorkspaceGitLabGroupDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.queries.people.GitLabPeopleAnswers.WorkspaceGitLabProjectDTO;
import de.tum.cit.aet.hephaestus.context.queries.people.ToolGroups.MemberQuery;
import de.tum.cit.aet.hephaestus.context.queries.people.VisibilityDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireWorkspaceAdminMembership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.audit.AuditExempt;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;

@WorkspaceScopedController
@TeamOnly
@RequestMapping("/work/gitlab")
@PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
@RequiredArgsConstructor
@Tag(name = "GitLab", description = "Groups and projects of GitLab")
public class GitLabPeopleController {
    private final GitLabPeople gitlab;

    @GetMapping("/groups")
    @Operation(operationId = "listWorkspaceGitLabGroups", summary = "List the groups and subgroups that you can see")
    public List<WorkspaceGitLabGroupDTO> listWorkspaceGitLabGroups(WorkspaceContext workspace) {
        return gitlab.groups(workspace.id());
    }

    @GetMapping("/groups/{id}/members")
    @Operation(
            operationId = "listGitLabGroupMembers",
            summary = "List the people in a group, by name",
            description = "Refused with 403 if you see the group but not who is in it.")
    public CursorPageDTO<GitLabMemberDTO> listGitLabGroupMembers(
            WorkspaceContext workspace,
            @PathVariable String id,
            @RequestParam(required = false) @Nullable String q,
            @RequestParam(required = false) @Nullable Boolean automated,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "50") int size) {
        return gitlab.members(workspace.id(), id, new MemberQuery(q, automated, cursor, size));
    }

    @PatchMapping("/groups/{id}")
    @RequireWorkspaceAdminMembership
    @AuditExempt(reason = "whether a group shows is a reporting view; the tool owns the group")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(
            operationId = "updateGitLabGroup",
            summary = "Hide a group from the members, or show it again",
            description = "It is hidden here only, not on the tool. Admins still see it.")
    public void updateGitLabGroup(
            WorkspaceContext workspace, @PathVariable String id, @Valid @RequestBody VisibilityDTO request) {
        gitlab.hideGroup(workspace.id(), id, request.hidden());
    }

    @GetMapping("/projects")
    @Operation(operationId = "listWorkspaceGitLabProjects", summary = "List the projects that you can open")
    public List<WorkspaceGitLabProjectDTO> listWorkspaceGitLabProjects(WorkspaceContext workspace) {
        return gitlab.projects(workspace.id());
    }

    @GetMapping("/projects/{id}/members")
    @Operation(operationId = "listGitLabProjectMembers", summary = "List the members of a project")
    @Parameter(name = "q", in = ParameterIn.QUERY, description = "Search by name", schema = @Schema(type = "string"))
    public CursorPageDTO<GitLabMemberDTO> listGitLabProjectMembers(
            WorkspaceContext workspace,
            @PathVariable String id,
            @Parameter(hidden = true) @RequestParam MultiValueMap<String, String> parameters,
            @RequestParam(required = false) @Nullable Boolean automated,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "50") int size) {
        if (!Set.of("q", "automated", "cursor", "size").containsAll(parameters.keySet())
                || parameters.values().stream().anyMatch(values -> values.size() != 1))
            throw new InvalidInputException("Choose one value for each of q, automated, cursor and size.");
        var q = parameters.getFirst("q");
        return gitlab.projectMembers(workspace.id(), id, new MemberQuery(q, automated, cursor, size));
    }

    @GetMapping("/memberships")
    @Operation(
            operationId = "listGitLabMemberships",
            summary = "List where people are on GitLab, one entry for each of their accounts",
            description = "Takes 1 to 50 keys of people, and me for yourself. Somebody whom you cannot see, or who has"
                    + " no account on GitLab, has no entry.")
    public List<GitLabMembershipsDTO> listGitLabMemberships(
            WorkspaceContext workspace, @RequestParam List<String> person) {
        return gitlab.memberships(workspace.id(), person);
    }
}
