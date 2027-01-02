package de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.principal.CurrentAccount;
import de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item.SlackChannelDTO.SlackChannelMembersDTO;
import de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item.SlackChannelDTO.SlackMembershipsDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import io.swagger.v3.oas.annotations.Operation;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

@TeamOnly
@WorkspaceScopedController
@RequestMapping("/work/slack")
@RequiredArgsConstructor
public class SlackChannelController {
    private final Optional<SlackChannels> channels;

    @GetMapping("/channels")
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

    @GetMapping("/channels/{channelId}/members")
    @RateLimited(RateLimit.PROVIDER_CALL)
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    @Operation(
            operationId = "listSlackChannelMembers",
            summary = "List the people of the workspace who are in a Slack channel, by name",
            description = "Takes q, a part of a name of the person or of an account of theirs.")
    public ResponseEntity<SlackChannelMembersDTO> listSlackChannelMembers(
            WorkspaceContext workspace,
            @PathVariable String channelId,
            @RequestParam(required = false) @Nullable String q) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(channels.map(all -> all.members(workspace.id(), CurrentAccount.requireId(), channelId, q))
                        .orElseThrow(() -> new EntityNotFoundException("Channel", channelId)));
    }

    @GetMapping("/memberships")
    @RateLimited(RateLimit.PROVIDER_CALL)
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    @Operation(
            operationId = "listSlackMemberships",
            summary = "List where people are on Slack, one entry for each of their accounts",
            description = "Takes 1 to 50 keys of people, and me for yourself. Somebody whom you cannot see, or who"
                    + " linked no Slack account, has no entry.")
    public ResponseEntity<List<SlackMembershipsDTO>> listSlackMemberships(
            WorkspaceContext workspace, @RequestParam List<String> person) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(channels.map(all -> all.memberships(workspace.id(), CurrentAccount.requireId(), person))
                        .orElseGet(List::of));
    }
}
