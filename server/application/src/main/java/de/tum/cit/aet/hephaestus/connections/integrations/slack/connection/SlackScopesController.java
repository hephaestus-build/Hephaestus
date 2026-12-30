package de.tum.cit.aet.hephaestus.connections.integrations.slack.connection;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimited;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageGrant;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.credential.SlackGrants;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.credential.SlackTokenAnswer;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.credential.SlackTokenAnswers;
import de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils;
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
import java.util.Set;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * Tells a workspace admin which scopes the workspace's Slack token lacks. A token keeps the scopes of its own
 * authorization, so a Slack app installed before a scope was added fails that scope's calls with {@code missing_scope}
 * until an admin reconnects Slack. Slack, not a stored copy, is asked each time, so the answer holds after a reconnect.
 */
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/slack/scopes")
@RequireAtLeastWorkspaceAdmin
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true", matchIfMissing = false)
@Tag(name = "Slack connection", description = "The scopes of the workspace's Slack connection")
@ApiResponse(
        responseCode = "403",
        description = "The account is not an admin of this workspace",
        content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
public class SlackScopesController {

    private final SlackGrants grants;
    private final SlackTokenAnswers answers;
    private final SlackOAuthClient slack;

    public SlackScopesController(SlackGrants grants, SlackTokenAnswers answers, SlackOAuthClient slack) {
        this.grants = grants;
        this.answers = answers;
        this.slack = slack;
    }

    @RateLimited(RateLimit.PROVIDER_CALL)
    @GetMapping
    @Operation(
            operationId = "getSlackScopes",
            summary = "List the Slack scopes that Hephaestus requests and the workspace's Slack token does not hold")
    @ApiResponse(responseCode = "200", description = "The scopes that the token does not hold")
    @ApiResponse(
            responseCode = "404",
            description = "The workspace does not exist, or the account cannot open it",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "412",
            description = "Slack is not connected, or its token no longer works",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "502",
            description = "Slack did not say which scopes the token holds",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<SlackScopesDTO> getSlackScopes(WorkspaceContext workspace) {
        MessageGrant grant = grants.find(workspace.id()).orElseThrow(SlackScopesController::notConnected);
        String token = tokenOf(grant);
        Set<String> granted;
        try {
            granted = slack.grantedScopes(grant.teamId(), token);
        } catch (SlackOAuthException e) {
            answers.answered(workspace.id(), token, SlackTokenAnswer.of(e.error()));
            throw e;
        }
        answers.answered(workspace.id(), token, SlackTokenAnswer.ACCEPTED);
        return ResponseEntity.ok(new SlackScopesDTO(SlackConnectionStrategy.DEFAULT_SCOPES.stream()
                .filter(scope -> !granted.contains(scope))
                .sorted()
                .toList()));
    }

    private String tokenOf(MessageGrant grant) {
        try {
            return grants.token(grant).token();
        } catch (ConnectionEndedException ended) {
            throw new SlackOAuthException("no_active_slack_connection", ended);
        }
    }

    private static SlackOAuthException notConnected() {
        return new SlackOAuthException("no_active_slack_connection");
    }

    /** The same problem shape as the other Slack routes, so an admin reads one kind of answer. */
    @ExceptionHandler(SlackOAuthException.class)
    ProblemDetail handleRefusal(SlackOAuthException refusal) {
        ProblemDetail problem = switch (refusal.error()) {
            case "no_active_slack_connection", "invalid_auth", "token_revoked" ->
                ProblemDetail.forStatusAndDetail(
                        HttpStatus.PRECONDITION_FAILED, "Reconnect Slack for this workspace, then try again.");
            case "missing_scope" ->
                ProblemDetail.forStatusAndDetail(
                        HttpStatus.PRECONDITION_FAILED,
                        "Reconnect Slack to grant the scopes Hephaestus requests, then try again.");
            case "scopes_not_reported" ->
                ProblemDetail.forStatusAndDetail(
                        HttpStatus.BAD_GATEWAY, "Slack did not say which scopes the token holds. Try again.");
            default ->
                ProblemDetail.forStatusAndDetail(
                        HttpStatus.BAD_GATEWAY,
                        "Slack rejected the request. Check the app access in Slack, then try again.");
        };
        problem.setTitle("Slack did not complete the request");
        problem.setProperty("slackError", LoggingUtils.sanitizeForLog(refusal.error()));
        return problem;
    }
}
