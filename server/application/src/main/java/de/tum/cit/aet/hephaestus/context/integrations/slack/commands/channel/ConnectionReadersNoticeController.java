package de.tum.cit.aet.hephaestus.context.integrations.slack.commands.channel;

import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.ConnectionChannelListDTO;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.ConnectionChannelService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.SlackConsentBlocks;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.audit.AuditExempt;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * The notice that tells the channels of one Slack connection who can read their threads. An admin reads its words
 * before it goes out. {@link SlackChannelConsentService} owns when a channel gets it.
 */
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/connections/{connectionId}/channels/readers-notice")
@RequireAtLeastWorkspaceAdmin
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true", matchIfMissing = false)
@RequiredArgsConstructor
@Tag(name = "Slack channels", description = "The channels that a Slack connection reads")
@ApiResponse(
        responseCode = "403",
        description = "The account is not an admin of this workspace",
        content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
@ApiResponse(
        responseCode = "404",
        description =
                "The workspace has no Slack connection with this ID, or it does not include one of the named channels",
        content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
public class ConnectionReadersNoticeController {
    private final ConnectionChannelService channels;

    @GetMapping
    @Operation(
            operationId = "getConnectionReadersNotice",
            summary = "The exact text of the notice that tells a channel who can read it in Hephaestus")
    @ApiResponse(responseCode = "200", description = "The text of the notice")
    public SlackReadersNoticeDTO getConnectionReadersNotice(
            WorkspaceContext workspace, @PathVariable long connectionId) {
        channels.requireSlackConnection(workspace.id(), connectionId);
        return new SlackReadersNoticeDTO(SlackConsentBlocks.readersNoticeText());
    }

    @PostMapping
    @Operation(
            operationId = "postConnectionReadersNotice",
            summary = "Post the notice about who can read a channel, in one channel or in several",
            description = "Safe to repeat: a channel that has the notice, waits for its post, or is not active stays as"
                    + " it is. A channel whose post failed gets a new attempt.")
    @ApiResponse(responseCode = "200", description = "Each named channel, with the state of its notice")
    @ApiResponse(
            responseCode = "400",
            description = "No channel is named, or too many",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The connection is not active",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @AuditExempt(reason = "Each request is recorded in the dedicated Slack consent audit")
    public ConnectionChannelListDTO postConnectionReadersNotice(
            WorkspaceContext workspace,
            @PathVariable long connectionId,
            @Valid @RequestBody PostReadersNoticeRequestDTO request) {
        return channels.postReadersNotice(workspace.id(), connectionId, request.nativeIds());
    }
}
