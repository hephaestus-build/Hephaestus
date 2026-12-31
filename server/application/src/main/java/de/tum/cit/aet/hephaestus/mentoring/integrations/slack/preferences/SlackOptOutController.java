package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.preferences;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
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
import org.springframework.web.bind.annotation.RequestMapping;

/** People whose Slack messages are excluded in this workspace. */
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/slack/channels")
@RequireAtLeastWorkspaceAdmin
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@Tag(name = "Slack channel activation", description = "Per-workspace Slack channel consent + activation")
@ApiResponse(
        responseCode = "403",
        description = "The account is not an admin of this workspace",
        content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
@RequiredArgsConstructor
public class SlackOptOutController {
    private final SlackOptOuts optOuts;

    @GetMapping("/opt-outs")
    @Operation(operationId = "listSlackOptOuts", summary = "List people whose Slack messages Hephaestus excludes")
    @ApiResponse(responseCode = "200", description = "Excluded senders, most recent exclusion first")
    @ApiResponse(
            responseCode = "404",
            description = "The workspace does not exist, or the account cannot open it",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<List<SlackOptOutDTO>> listSlackOptOuts(WorkspaceContext workspace) {
        return ResponseEntity.ok(optOuts.list(workspace.id()));
    }
}
