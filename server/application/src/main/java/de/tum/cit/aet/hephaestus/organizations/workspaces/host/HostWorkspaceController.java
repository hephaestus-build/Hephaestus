package de.tum.cit.aet.hephaestus.organizations.workspaces.host;

import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.organizations.workspaces.host.dto.HostWorkspaceDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.SharedWorkAiPermission;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceMemberships;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Comparator;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The workspaces where an editor host's session can ask for a review of a board. The host
 * names the chosen one in the path of every later call.
 */
@RestController
@ConditionalOnServerRole
@RequestMapping("/host/workspaces")
@Tag(name = "Host")
@SecurityRequirement(name = "hostSession")
@RequiredArgsConstructor
public class HostWorkspaceController {
    private final WorkspaceMemberships members;
    private final Workspaces summaries;
    private final WorkspaceQueries workspaces;
    private final SharedWorkAiPermission sharedWorkAi;

    @GetMapping
    @Operation(
            operationId = "listHostWorkspaces",
            summary = "List the workspaces of this session's account",
            description = "The active workspaces where the session's account is a current member, in name order. A"
                    + " personal space is not among them.")
    public List<HostWorkspaceDTO> list(@AuthenticationPrincipal HostSessionPrincipal session) {
        return summaries.findAll(members.workspaceIds(session.accountId())).values().stream()
                .filter(workspace -> !workspace.personal())
                .filter(workspace ->
                        members.activeRole(workspace.id(), session.accountId()).isPresent())
                .flatMap(workspace -> workspaces
                        .findById(workspace.id())
                        .filter(WorkspaceQueries.ReviewWorkspace::active)
                        .map(state -> new HostWorkspaceDTO(
                                workspace.slug(),
                                workspace.displayName(),
                                sharedWorkAi.takesBoardReviews(state),
                                managesPractices(workspace.id(), session.accountId())))
                        .stream())
                .sorted(Comparator.comparing(HostWorkspaceDTO::name, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(HostWorkspaceDTO::slug))
                .toList();
    }

    private boolean managesPractices(long workspaceId, long accountId) {
        return members.activeRole(workspaceId, accountId)
                .filter(role -> role.isAtLeast(WorkspaceRole.ADMIN))
                .isPresent();
    }
}
