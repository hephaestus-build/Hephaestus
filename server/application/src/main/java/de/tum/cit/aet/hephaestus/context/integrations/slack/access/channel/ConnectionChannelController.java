package de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.access.RecentSignInExempt;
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
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * The channels that one Slack connection reads. An admin sees the name and the ID of a channel here, and never
 * how much was written in it. Faults of Slack are answered by {@link SlackChannelControllerAdvice}.
 */
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/connections/{connectionId}/channels")
@RequireAtLeastWorkspaceAdmin
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true", matchIfMissing = false)
@RequiredArgsConstructor
@Validated
@Tag(name = "Slack channels", description = "The channels that a Slack connection reads")
@ApiResponse(
        responseCode = "403",
        description = "The account is not an admin of this workspace",
        content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
@ApiResponse(
        responseCode = "404",
        description = "The workspace has no Slack connection with this ID, or it does not include this channel",
        content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
public class ConnectionChannelController {
    private static final String CONSENT =
            "Channel consent transitions are recorded in the dedicated Slack consent audit";

    private final ConnectionChannelService channels;

    @GetMapping
    @Operation(operationId = "listConnectionChannels", summary = "List the channels of a Slack connection")
    @ApiResponse(responseCode = "200", description = "Each included channel, also a paused one")
    public ConnectionChannelListDTO listConnectionChannels(
            WorkspaceContext workspace, @PathVariable long connectionId) {
        return channels.list(workspace.id(), connectionId);
    }

    @RateLimited(RateLimit.PROVIDER_CALL)
    @GetMapping("/available")
    @Operation(
            operationId = "listAvailableConnectionChannels",
            summary = "Ask Slack which channels the connection can read and does not include")
    @ApiResponse(responseCode = "200", description = "The channels. The answer is not cached")
    @ApiResponse(
            responseCode = "400",
            description = "The search is too long",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The connection is not active",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "412",
            description = "Slack is not connected, or its token or a scope no longer works",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "502",
            description = "Slack gave no complete answer, or it limits requests",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<AvailableChannelsDTO> listAvailableConnectionChannels(
            WorkspaceContext workspace,
            @PathVariable long connectionId,
            @RequestParam(required = false) @Size(max = 200) @Nullable String q) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(channels.available(workspace.id(), connectionId, q));
    }

    @RateLimited(RateLimit.PROVIDER_CALL)
    @PostMapping
    @Operation(operationId = "includeConnectionChannels", summary = "Include channels in what a Slack connection reads")
    @ApiResponse(responseCode = "200", description = "Each channel of the request, included or refused")
    @ApiResponse(
            responseCode = "400",
            description = "The request names no channel, too many, or one without an ID",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The connection is not active",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "412",
            description = "Slack is not connected, or its token or a scope no longer works",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @AuditExempt(reason = CONSENT)
    public IncludedChannelsDTO includeConnectionChannels(
            WorkspaceContext workspace,
            @PathVariable long connectionId,
            @Valid @RequestBody IncludeChannelsRequestDTO request) {
        return channels.include(workspace.id(), connectionId, request.channels());
    }

    @GetMapping("/{nativeId}")
    @Operation(
            operationId = "getConnectionChannel",
            summary = "Read one channel of a Slack connection, and what its end removes")
    @ApiResponse(responseCode = "200", description = "The channel")
    public ConnectionChannelDetailDTO getConnectionChannel(
            WorkspaceContext workspace, @PathVariable long connectionId, @PathVariable String nativeId) {
        return channels.one(workspace.id(), connectionId, nativeId);
    }

    @PatchMapping("/{nativeId}")
    @Operation(
            operationId = "updateConnectionChannel",
            summary = "Activate, pause or resume a channel. Its messages stay")
    @ApiResponse(responseCode = "200", description = "The channel after the change")
    @ApiResponse(
            responseCode = "400",
            description = "The consent is absent or not one that an admin can choose",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The connection is not active, or the consent cannot change to this state now",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @AuditExempt(reason = CONSENT)
    public ConnectionChannelDTO updateConnectionChannel(
            WorkspaceContext workspace,
            @PathVariable long connectionId,
            @PathVariable String nativeId,
            @Valid @RequestBody UpdateConnectionChannelRequestDTO request) {
        return channels.update(workspace.id(), connectionId, nativeId, request.consent(), request.reason());
    }

    @GetMapping("/{nativeId}/consent-events")
    @Operation(
            operationId = "listConnectionChannelConsentEvents",
            summary = "The immutable history of the consent for one Slack channel")
    @ApiResponse(responseCode = "200", description = "Each change of consent, oldest first")
    public List<SlackChannelConsentEventDTO> listConnectionChannelConsentEvents(
            WorkspaceContext workspace, @PathVariable long connectionId, @PathVariable String nativeId) {
        return channels.consentEvents(workspace.id(), connectionId, nativeId);
    }

    @RecentSignInExempt(
            reason = "a workspace admin can include the channel again, and the channel is asked for its consent again")
    @DeleteMapping("/{nativeId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(
            operationId = "endConnectionChannel",
            summary = "End a channel: withdraw its consent and erase its messages in Hephaestus")
    @ApiResponse(responseCode = "204", description = "The connection does not include the channel anymore")
    @ApiResponse(
            responseCode = "400",
            description = "The version is absent",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The connection is not active, or the channel changed since",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @AuditExempt(reason = CONSENT)
    public void endConnectionChannel(
            WorkspaceContext workspace,
            @PathVariable long connectionId,
            @PathVariable String nativeId,
            @RequestParam @NotBlank @Size(max = 64) String version) {
        channels.end(workspace.id(), connectionId, nativeId, version);
    }
}
