package de.tum.cit.aet.hephaestus.mentor.integrations.slack.item;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.auth.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.item.SlackChannelDTO.SlackChannelMembersDTO;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;

@TeamOnly
@WorkspaceScopedController
@RequestMapping("/work/slack/channels")
@RequiredArgsConstructor
public class SlackChannelController {
    private final Optional<SlackChannels> channels;

    @GetMapping
    @RateLimited(RateLimit.PROVIDER_CALL)
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    @Operation(
            operationId = "listReadableSlackChannels",
            summary = "List the Slack channels in which you can read threads, by name")
    public ResponseEntity<List<SlackChannelDTO>> listReadableSlackChannels(WorkspaceContext workspace) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(channels.map(all -> all.list(workspace.id(), CurrentAccount.requireId()))
                        .orElseGet(List::of));
    }

    @GetMapping("/{channelId}/members")
    @RateLimited(RateLimit.PROVIDER_CALL)
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    @Operation(
            operationId = "listSlackChannelMembers",
            summary = "List the people of the workspace who are in a Slack channel, by name")
    public ResponseEntity<SlackChannelMembersDTO> listSlackChannelMembers(
            WorkspaceContext workspace, @PathVariable String channelId) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(channels.map(all -> all.members(workspace.id(), CurrentAccount.requireId(), channelId))
                        .orElseThrow(() -> new EntityNotFoundException("Channel", channelId)));
    }
}
