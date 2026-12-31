package de.tum.cit.aet.hephaestus.mentor.integrations.slack.channel;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditExempt;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.channel.SlackChannelConsentService.RegistrationOutcome;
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
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * Per-workspace Slack channel activation control plane: drives a monitored channel's consent lifecycle
 * ({@code PENDING → ACTIVE ⇄ PAUSED → REVOKED}). Slack-workspace admin ≠ Hephaestus admin, so activation lives in
 * the webapp admin plane guarded by {@link RequireAtLeastWorkspaceAdmin}, never in a Slack modal.
 *
 * <p>Revocation (+ erasure) is expressed only as {@code PATCH consentState=REVOKED} — deliberately no {@code DELETE}:
 * the audit events survive erasure, and {@code register()} starts a new setup at {@code PENDING}.
 *
 * <p>The path variable is the Slack channel id — the natural key {@code (workspace_id, slack_channel_id)}. Every
 * method scopes on the {@link WorkspaceContext} workspace id, so a channel of another workspace resolves to 404.
 * Illegal transitions surface as {@code 409 ProblemDetail} through {@link SlackChannelControllerAdvice}.
 */
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/slack/channels")
@RequireAtLeastWorkspaceAdmin
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true", matchIfMissing = false)
@Validated
@Tag(name = "Slack channel activation", description = "Per-workspace Slack channel consent + activation")
@ApiResponse(
        responseCode = "403",
        description = "The account is not an admin of this workspace",
        content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
public class SlackChannelAdminController {

    private final SlackChannelConsentService consentService;
    private final SlackChannelDirectoryService directoryService;

    public SlackChannelAdminController(
            SlackChannelConsentService consentService, SlackChannelDirectoryService directoryService) {
        this.consentService = consentService;
        this.directoryService = directoryService;
    }

    @GetMapping
    @Operation(
            operationId = "listSlackChannels",
            summary = "List the workspace's allow-listed Slack channels with their consent state")
    @ApiResponse(responseCode = "200", description = "Each channel that the workspace allows, with its consent state")
    @ApiResponse(
            responseCode = "404",
            description = "The workspace does not exist, or the account cannot open it",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<List<SlackMonitoredChannelDTO>> listSlackChannels(WorkspaceContext workspace) {
        return ResponseEntity.ok(consentService.listChannels(workspace.id()));
    }

    @RateLimited(RateLimit.PROVIDER_CALL)
    @GetMapping("/candidates")
    @Operation(
            operationId = "listSlackChannelCandidates",
            summary = "List Slack channels available to add to monitoring")
    @ApiResponse(
            responseCode = "200",
            description = "Each channel that Slack returned")
    @ApiResponse(
            responseCode = "404",
            description = "The workspace does not exist, or the account cannot open it",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "412",
            description = "Slack is not connected, or its token or a scope no longer works",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "502",
            description = "Slack gave no complete answer, or it limits requests",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<List<SlackChannelCandidateDTO>> listSlackChannelCandidates(WorkspaceContext workspace) {
        return ResponseEntity.ok(directoryService.listCandidates(workspace.id()));
    }

    @RateLimited(RateLimit.PROVIDER_CALL)
    @PostMapping
    @Operation(
            operationId = "registerSlackChannel",
            summary = "Allow-list a Slack channel (lands in PENDING; idempotent on the natural key)")
    @ApiResponse(responseCode = "201", description = "The channel is new on the list and waits for consent")
    @ApiResponse(responseCode = "200", description = "The channel was already on the list")
    @ApiResponse(
            responseCode = "400",
            description = "The channel ID is absent or not valid",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "Slack is not connected for this workspace",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "412",
            description = "Slack is not connected, or its token no longer works",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @AuditExempt(reason = "Channel consent transitions are recorded in the dedicated Slack consent audit")
    public ResponseEntity<SlackMonitoredChannelDTO> registerSlackChannel(
            WorkspaceContext workspace, @Valid @RequestBody RegisterSlackChannelRequestDTO request) {
        RegistrationOutcome outcome = consentService.register(
                workspace.id(), request.slackChannelId(), request.channelName(), EventSteps.untracked());
        return ResponseEntity.status(outcome.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(outcome.channel());
    }

    @GetMapping("/readers-notice")
    @Operation(
            operationId = "getSlackReadersNotice",
            summary = "The exact text of the notice that tells a channel who can read it in Hephaestus")
    @ApiResponse(responseCode = "200", description = "The text of the notice")
    @ApiResponse(
            responseCode = "404",
            description = "The workspace does not exist, or the account cannot open it",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<SlackReadersNoticeDTO> getSlackReadersNotice(WorkspaceContext workspace) {
        return ResponseEntity.ok(new SlackReadersNoticeDTO(SlackConsentBlocks.readersNoticeText()));
    }

    @PostMapping("/readers-notice")
    @Operation(
            operationId = "postSlackReadersNotice",
            summary = "Post the notice about who can read a channel, in one channel or in several",
            description = "Safe to repeat: a channel that has the notice, waits for its post, or is not active stays as"
                    + " it is. A channel whose post failed gets a new attempt.")
    @ApiResponse(responseCode = "200", description = "Each named channel, with the state of its notice")
    @ApiResponse(
            responseCode = "400",
            description = "No channel is named, or too many",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no channel with one of these IDs, or Slack is not connected",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @AuditExempt(reason = "Each request is recorded in the dedicated Slack consent audit")
    public ResponseEntity<List<SlackMonitoredChannelDTO>> postSlackReadersNotice(
            WorkspaceContext workspace, @Valid @RequestBody PostSlackReadersNoticeRequestDTO request) {
        return ResponseEntity.ok(consentService.postReadersNotice(workspace.id(), request.slackChannelIds()));
    }

    @PatchMapping("/{slackChannelId}")
    @Operation(
            operationId = "updateSlackChannelConsent",
            summary = "Transition a Slack channel to a target consent state (activate / pause / resume / revoke)")
    @ApiResponse(responseCode = "200", description = "The channel after the change")
    @ApiResponse(
            responseCode = "400",
            description = "The consent state is absent or not one that an admin can choose",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no channel with this ID, or Slack is not connected",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The channel cannot change from its current state to this one",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @AuditExempt(reason = "Channel consent transitions are recorded in the dedicated Slack consent audit")
    public ResponseEntity<SlackMonitoredChannelDTO> updateSlackChannelConsent(
            WorkspaceContext workspace,
            @PathVariable String slackChannelId,
            @Valid @RequestBody UpdateSlackChannelConsentRequestDTO request) {
        return ResponseEntity.ok(consentService.transition(
                workspace.id(), slackChannelId, request.consentState().state(), request.reason()));
    }

    @GetMapping("/{slackChannelId}/consent-events")
    @Operation(
            operationId = "listSlackChannelConsentEvents",
            summary = "The immutable consent-transition audit trail of one Slack channel")
    @ApiResponse(responseCode = "200", description = "Each change of consent, oldest first")
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no channel with this ID",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<List<SlackChannelConsentEventDTO>> listSlackChannelConsentEvents(
            WorkspaceContext workspace, @PathVariable String slackChannelId) {
        return ResponseEntity.ok(consentService.listConsentEvents(workspace.id(), slackChannelId));
    }
}
