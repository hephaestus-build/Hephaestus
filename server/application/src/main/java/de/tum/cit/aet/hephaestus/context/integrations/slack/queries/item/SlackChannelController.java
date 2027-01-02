package de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.principal.CurrentAccount;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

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
}
