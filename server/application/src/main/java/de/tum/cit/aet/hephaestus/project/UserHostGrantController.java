package de.tum.cit.aet.hephaestus.project;

import de.tum.cit.aet.hephaestus.core.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.core.auth.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.core.exception.ProblemType;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.core.web.ApiPath;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnServerRole
@RequestMapping(UserHostGrantController.PATH)
@Tag(name = "Account")
@PreAuthorize("isAuthenticated()")
@RequiredArgsConstructor
public class UserHostGrantController {

    static final String PATH = "/user/host-grants";

    private final HostGrantAuthenticator grants;

    public record HostGrantDTO(
            @NonNull UUID grantId,
            @NonNull HostKind hostKind,
            @NonNull HostGrantTeamDTO team,
            @NonNull HostGrantWorkspaceDTO workspace,
            @NonNull Instant issuedAt,
            @NonNull Instant expiresAt) {}

    public record HostGrantTeamDTO(
            @NonNull UUID id, @NonNull String name) {}

    public record HostGrantWorkspaceDTO(
            @NonNull String slug, @NonNull String name) {}

    @GetMapping
    @Operation(operationId = "listHostGrants", summary = "List your connected editor hosts")
    public List<HostGrantDTO> list() {
        return grants.listOpen(CurrentAccount.requireId()).stream()
                .map(grant -> new HostGrantDTO(
                        grant.id(),
                        grant.hostKind(),
                        new HostGrantTeamDTO(grant.teamId(), grant.teamName()),
                        new HostGrantWorkspaceDTO(grant.workspaceSlug(), grant.workspaceName()),
                        grant.issuedAt(),
                        grant.expiresAt()))
                .toList();
    }

    @DeleteMapping("/{grantId}")
    @RecentSignInExempt(reason = "Disconnecting only ends the caller's own grant. They can pair the editor again.")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(operationId = "revokeHostGrant", summary = "Disconnect an editor host from your account")
    @ApiResponse(responseCode = "204", description = "Editor disconnected")
    @ApiResponse(responseCode = "404", description = "The grant is not available to the account")
    public void revoke(@PathVariable UUID grantId) {
        if (!grants.end(CurrentAccount.requireId(), grantId)) {
            var problem = ProblemType.GRANT_UNAVAILABLE.problem(
                    HttpStatus.NOT_FOUND,
                    "We could not disconnect this editor",
                    "Refresh your list of connected editors.");
            problem.setInstance(URI.create(ApiPath.of(PATH)));
            throw new ErrorResponseException(HttpStatus.NOT_FOUND, problem, null);
        }
    }
}
