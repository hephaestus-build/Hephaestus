package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.preferences;

import de.tum.cit.aet.hephaestus.accounts.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.server.ResponseStatusException;

/** The owner's grant to use their personal context in this workspace's Slack DMs. Only the person gives or ends it. */
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/slack/me/personal-context")
@PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
@Tag(name = "Slack User Preferences", description = "Current user's Slack privacy preferences")
@ApiResponse(
        responseCode = "403",
        description = "The request does not come from the person in the web app",
        content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
class SlackPersonalContextController {

    private final SlackPersonalContextService service;
    private final SlackUserPreferencesService preferences;

    SlackPersonalContextController(SlackPersonalContextService service, SlackUserPreferencesService preferences) {
        this.service = service;
        this.preferences = preferences;
    }

    @PutMapping
    @Operation(
            summary = "Use your personal context in this workspace's Slack direct messages",
            operationId = "grantSlackPersonalContext")
    @ApiResponse(
            responseCode = "200",
            description = "Granted",
            content = @Content(schema = @Schema(implementation = WorkspaceSlackPreferencesDTO.class)))
    @ApiResponse(
            responseCode = "400",
            description = "The version of the terms is absent or not valid",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description =
                    "Slack is not connected for this workspace, or the account has no link to its Slack workspace",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "Reload if the terms, Slack connection or account changed",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    ResponseEntity<WorkspaceSlackPreferencesDTO> grant(
            WorkspaceContext workspace, @Valid @RequestBody GrantSlackPersonalContextRequestDTO request) {
        long account = owner();
        service.grant(workspace.id(), account, request.termsVersion(), request.bindingRevision());
        return ResponseEntity.ok(preferences.forWorkspace(account, workspace.slug()));
    }

    @DeleteMapping
    @RecentSignInExempt(reason = "turns personal context off, which narrows access; the person can turn it on again")
    @Operation(
            summary = "Stop using your personal context in this workspace's Slack direct messages",
            operationId = "revokeSlackPersonalContext")
    @ApiResponse(responseCode = "204", description = "Revoked, or there was no grant to revoke")
    @ApiResponse(
            responseCode = "404",
            description = "The workspace does not exist, or the account cannot open it",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    ResponseEntity<Void> revoke(WorkspaceContext workspace) {
        service.revoke(workspace.id(), owner());
        return ResponseEntity.noContent().build();
    }

    /** The grant is chosen in the web app: not by an installed client, and not by anyone acting for the person. */
    static long owner() {
        PersonAct act = PersonAct.fromPrincipal();
        if (act.client() != PersonAct.Client.BROWSER) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Choose this in the Hephaestus web app.");
        }
        return act.requireSelf();
    }
}
