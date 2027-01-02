package de.tum.cit.aet.hephaestus.mentoring.conversations.settings;

import de.tum.cit.aet.hephaestus.accounts.account.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;

/** Every member reads the switches, because a switch that is off explains why Hephaestus does not answer. */
@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@Tag(name = "Mentoring Settings", description = "Where Hephaestus takes part in conversations")
@RequiredArgsConstructor
public class MentoringSettingsController {
    private final MentoringSettingsService settings;

    @GetMapping("/mentoring-settings")
    @Operation(summary = "Get whether Hephaestus takes part in the conversations of the workspace")
    @PreAuthorize("@workspaceSecure.isMember()")
    public MentoringSettingsDTO getMentoringSettings(WorkspaceContext workspace) {
        return settings.get(workspace);
    }

    @PatchMapping("/mentoring-settings")
    @Operation(summary = "Turn the shared or the private conversations of the workspace on or off")
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "MENTORING_SETTINGS")
    public MentoringSettingsDTO updateMentoringSettings(
            WorkspaceContext workspace, @Valid @RequestBody UpdateConversationsRequestDTO change) {
        return settings.update(workspace, change);
    }

    @GetMapping("/connections/{connectionId}/conversations")
    @Operation(summary = "Get whether Hephaestus takes part in the conversations of a connection")
    @ApiResponse(responseCode = "200", description = "The switches that the tool of the connection has")
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no connection with this ID",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @PreAuthorize("@workspaceSecure.isMember()")
    public ConnectionConversationsDTO getConnectionConversations(
            WorkspaceContext workspace, @PathVariable long connectionId) {
        return settings.getConnection(workspace, connectionId);
    }

    @PatchMapping("/connections/{connectionId}/conversations")
    @Operation(summary = "Turn the shared or the private conversations of a connection on or off")
    @ApiResponse(responseCode = "200", description = "The switches after the change")
    @ApiResponse(
            responseCode = "400",
            description = "The tool of the connection does not have these conversations",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "403",
            description = "The account is not an admin of this workspace or needs a recent sign-in",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no connection with this ID",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "MENTORING_SETTINGS")
    @RequiresRecentSignIn(refusal = "CONNECTION_CONVERSATIONS")
    public ConnectionConversationsDTO updateConnectionConversations(
            WorkspaceContext workspace,
            @PathVariable long connectionId,
            @Valid @RequestBody UpdateConversationsRequestDTO change) {
        return settings.updateConnection(workspace, connectionId, change);
    }
}
