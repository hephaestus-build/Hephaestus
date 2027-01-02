package de.tum.cit.aet.hephaestus.context.integrations.slack.access.preferences;

import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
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
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

abstract class SlackUserPreferencesController {

    protected final SlackUserPreferencesService service;

    SlackUserPreferencesController(SlackUserPreferencesService service) {
        this.service = service;
    }

    /**
     * The account id from the verified cookie-JWT. Both failure branches surface the same generic 401 (rendered as
     * RFC-7807 by Spring's problemdetails support) — the subject-shape detail is an internal matter that must not
     * leak into the response body.
     */
    protected static long accountId(JwtAuthenticationToken auth) {
        if (auth == null || auth.getToken() == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "You are not authenticated.");
        }
        try {
            return Long.parseLong(auth.getToken().getSubject());
        } catch (NumberFormatException e) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "You are not authenticated.", e);
        }
    }
}

@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@RestController
@RequestMapping("/user/slack/preferences")
@PreAuthorize("isAuthenticated()")
@Tag(name = "Slack User Preferences", description = "Current user's Slack privacy preferences")
class SlackUserPreferencesUserController extends SlackUserPreferencesController {

    SlackUserPreferencesUserController(SlackUserPreferencesService service) {
        super(service);
    }

    @GetMapping
    @Operation(summary = "Get current user's Slack preferences", operationId = "getSlackUserPreferences")
    @ApiResponse(
            responseCode = "200",
            description = "The preferences for each workspace where the account has a Slack link")
    ResponseEntity<SlackUserPreferencesDTO> get(JwtAuthenticationToken auth) {
        return ResponseEntity.ok(service.listForAccount(accountId(auth)));
    }
}

@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/slack/me/preferences")
@PreAuthorize("@workspaceSecure.isMember()")
@Tag(name = "Slack User Preferences", description = "Current user's Slack privacy preferences")
class WorkspaceSlackPreferencesController extends SlackUserPreferencesController {

    WorkspaceSlackPreferencesController(SlackUserPreferencesService service) {
        super(service);
    }

    @PatchMapping
    @Operation(
            summary = "Update current user's Slack workspace preferences",
            operationId = "updateSlackUserPreferences")
    @ApiResponse(responseCode = "200", description = "The preferences for this workspace")
    @ApiResponse(
            responseCode = "400",
            description = "The choice is absent",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "Slack is not connected for this workspace, or the account has no Slack link for its team",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "Slack must be connected again before the messages can be allowed",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    ResponseEntity<WorkspaceSlackPreferencesDTO> update(
            WorkspaceContext workspace,
            JwtAuthenticationToken auth,
            @Valid @RequestBody UpdateSlackUserPreferencesRequestDTO request) {
        return ResponseEntity.ok(service.updateChannelMessagesAllowed(
                workspace.id(),
                accountId(auth),
                Boolean.TRUE.equals(request.channelMessagesAllowed()),
                request.bindingRevision()));
    }
}
