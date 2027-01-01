package de.tum.cit.aet.hephaestus.context.integrations.github.queries.people;

import de.tum.cit.aet.hephaestus.context.integrations.github.queries.people.GitHubPeopleAnswers.GitHubAccessDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.queries.people.GitHubPeopleAnswers.GitHubMemberDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.queries.people.GitHubPeopleAnswers.GitHubMembershipsDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.queries.people.GitHubPeopleAnswers.GitHubOrganizationDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.queries.people.GitHubPeopleAnswers.GitHubRepositoryDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.queries.people.GitHubPeopleAnswers.GitHubTeamDTO;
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
@RequestMapping("/work/github")
@PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
@RequiredArgsConstructor
@Tag(name = "GitHub", description = "Organizations, teams and repositories of GitHub")
public class GitHubPeopleController {
    private final GitHubPeople github;

    @GetMapping("/organizations")
    @Operation(operationId = "listGitHubOrganizations", summary = "List the organizations that you can see")
    public List<GitHubOrganizationDTO> listGitHubOrganizations(WorkspaceContext workspace) {
        return github.organizations(workspace.id());
    }

    @GetMapping("/organizations/{id}/members")
    @Operation(
            operationId = "listGitHubOrganizationMembers",
            summary = "List the people in an organization, by name",
            description = "Refused with 403 if you see the organization but not who is in it.")
    public CursorPageDTO<GitHubMemberDTO> listGitHubOrganizationMembers(
            WorkspaceContext workspace,
            @PathVariable String id,
            @RequestParam(required = false) @Nullable String q,
            @RequestParam(required = false) @Nullable Boolean automated,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "50") int size) {
        return github.organizationMembers(workspace.id(), id, new MemberQuery(q, automated, cursor, size));
    }

    @GetMapping("/teams")
    @Operation(operationId = "listGitHubTeams", summary = "List the teams that you can see")
    public List<GitHubTeamDTO> listGitHubTeams(WorkspaceContext workspace) {
        return github.teams(workspace.id());
    }

    @GetMapping("/teams/{id}/members")
    @Operation(
            operationId = "listGitHubTeamMembers",
            summary = "List the people in a team, by name",
            description = "Refused with 403 if you see the team but not who is in it.")
    public CursorPageDTO<GitHubMemberDTO> listGitHubTeamMembers(
            WorkspaceContext workspace,
            @PathVariable String id,
            @RequestParam(required = false) @Nullable String q,
            @RequestParam(required = false) @Nullable Boolean automated,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "50") int size) {
        return github.teamMembers(workspace.id(), id, new MemberQuery(q, automated, cursor, size));
    }

    @PatchMapping("/teams/{id}")
    @RequireWorkspaceAdminMembership
    @AuditExempt(reason = "whether a team shows is a reporting view; the tool owns the team")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(
            operationId = "updateGitHubTeam",
            summary = "Hide a team from the members, or show it again",
            description = "It is hidden here only, not on the tool. Admins still see it.")
    public void updateGitHubTeam(
            WorkspaceContext workspace, @PathVariable String id, @Valid @RequestBody VisibilityDTO request) {
        github.hideTeam(workspace.id(), id, request.hidden());
    }

    @GetMapping("/repositories")
    @Operation(operationId = "listGitHubRepositories", summary = "List the repositories that you can open")
    public List<GitHubRepositoryDTO> listGitHubRepositories(WorkspaceContext workspace) {
        return github.repositories(workspace.id());
    }

    @GetMapping("/repositories/{id}/access")
    @Operation(operationId = "listGitHubRepositoryAccess", summary = "List the known readers of a repository")
    @Parameter(name = "q", in = ParameterIn.QUERY, description = "Search by name", schema = @Schema(type = "string"))
    public CursorPageDTO<GitHubAccessDTO> listGitHubRepositoryAccess(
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
        return github.access(workspace.id(), id, new MemberQuery(q, automated, cursor, size));
    }

    @GetMapping("/memberships")
    @Operation(
            operationId = "listGitHubMemberships",
            summary = "List where people are on GitHub, one entry for each of their accounts",
            description = "Takes 1 to 50 keys of people, and me for yourself. Somebody whom you cannot see, or who has"
                    + " no account on GitHub, has no entry.")
    public List<GitHubMembershipsDTO> listGitHubMemberships(
            WorkspaceContext workspace, @RequestParam List<String> person) {
        return github.memberships(workspace.id(), person);
    }
}
