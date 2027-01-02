package de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.principal.CurrentAccount;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item.SlackThreadDTO.SlackMessageDTO;
import de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item.SlackThreadDTO.SlackThreadRowDTO;
import de.tum.cit.aet.hephaestus.context.queries.AdmittedWorkService;
import de.tum.cit.aet.hephaestus.context.queries.WorkCountDTO;
import de.tum.cit.aet.hephaestus.context.queries.WorkItemPageDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

@TeamOnly
@WorkspaceScopedController
@RequestMapping("/work/slack")
@RequiredArgsConstructor
public class SlackThreadController {
    private final AdmittedWorkService work;
    private final Optional<SlackThreads> threads;

    @Schema(name = "SlackThreadPage")
    public record SlackThreadPageDTO(
            @NonNull WorkItemPageDTO work, @NonNull SlackThreadDTO thread) {}

    @GetMapping("/threads")
    @RateLimited(RateLimit.PROVIDER_CALL)
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    @Operation(
            operationId = "listSlackThreads",
            summary = "List the Slack threads that you may open, last message first")
    public CursorPageDTO<SlackThreadRowDTO> listSlackThreads(
            WorkspaceContext workspace,
            @ParameterObject SlackThreads.Filter filter,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "50") int size,
            @Parameter(hidden = true) @RequestParam MultiValueMap<String, String> parameters) {
        SlackThreads.Filter.check(parameters, Set.of("cursor", "size"));
        return threads.map(all -> all.list(workspace.id(), CurrentAccount.requireId(), filter, cursor, size))
                .orElseGet(CursorPageDTO::empty);
    }

    @GetMapping("/insights")
    @RateLimited(RateLimit.PROVIDER_CALL)
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    @Operation(
            operationId = "getSlackInsights",
            summary = "Count the Slack threads that you may open, also by channel, with the same filter as the list")
    public ResponseEntity<SlackInsightsDTO> getSlackInsights(
            WorkspaceContext workspace,
            @ParameterObject SlackThreads.Filter filter,
            @Parameter(hidden = true) @RequestParam MultiValueMap<String, String> parameters) {
        SlackThreads.Filter.check(parameters, Set.of());
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(threads.map(all -> all.insights(workspace.id(), CurrentAccount.requireId(), filter))
                        .orElseGet(() -> new SlackInsightsDTO(
                                new WorkCountDTO(0, filter.query(), null), null, 0, Instant.now(), true, List.of())));
    }

    @GetMapping("/threads/{itemId}")
    @RateLimited(RateLimit.PROVIDER_CALL)
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    @Operation(
            operationId = "getSlackThread",
            summary = "Read one Slack thread with its newest messages and its related work")
    public ResponseEntity<SlackThreadPageDTO> getSlackThread(WorkspaceContext workspace, @PathVariable String itemId) {
        var opened = open(workspace, itemId, null);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new SlackThreadPageDTO(opened.work(), opened.content()));
    }

    @GetMapping("/threads/{itemId}/messages")
    @RateLimited(RateLimit.PROVIDER_CALL)
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    @Operation(
            operationId = "listSlackThreadMessages",
            summary = "List the older messages of one Slack thread, newest first")
    public ResponseEntity<CursorPageDTO<SlackMessageDTO>> listSlackThreadMessages(
            WorkspaceContext workspace,
            @PathVariable String itemId,
            @RequestParam @Schema(description = "From earlier of the thread, or from the page before") String cursor) {
        var part = open(workspace, itemId, SlackThreads.position(cursor)).content();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new CursorPageDTO<>(part.messages().reversed(), part.earlier()));
    }

    private AdmittedWorkService.Opened<SlackThreadDTO> open(
            WorkspaceContext workspace, String itemId, @Nullable String before) {
        return work.open(
                workspace.id(),
                PersonAct.fromPrincipal(),
                itemId,
                IntegrationKind.SLACK,
                ThreadEvents.THREAD,
                root -> threads.flatMap(all -> all.thread(root, before)));
    }
}
