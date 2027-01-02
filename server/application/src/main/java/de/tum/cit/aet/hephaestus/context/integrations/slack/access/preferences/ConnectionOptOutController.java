package de.tum.cit.aet.hephaestus.context.integrations.slack.access.preferences;

import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;

/** People whose Slack messages are excluded in this workspace. */
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/connections/{connectionId}/opt-outs")
@RequireAtLeastWorkspaceAdmin
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@Tag(name = "Slack channels", description = "The channels that a Slack connection reads")
@ApiResponse(
        responseCode = "403",
        description = "The account is not an admin of this workspace",
        content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
@RequiredArgsConstructor
public class ConnectionOptOutController {
    private final SlackOptOuts optOuts;

    @GetMapping
    @Operation(operationId = "listConnectionOptOuts", summary = "List people whose Slack messages Hephaestus excludes")
    @ApiResponse(responseCode = "200", description = "Excluded senders, most recent exclusion first")
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no Slack connection with this ID",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<List<SlackOptOutDTO>> listConnectionOptOuts(
            WorkspaceContext workspace, @PathVariable long connectionId) {
        return ResponseEntity.ok(optOuts.list(workspace.id(), connectionId));
    }
}
