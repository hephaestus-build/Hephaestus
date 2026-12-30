package de.tum.cit.aet.hephaestus.mentor.conversation.web;

import de.tum.cit.aet.hephaestus.accounts.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationDeletions;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationReadDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationThreadDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTimeline;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.ConversationScopeEpoch;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * The developer's Hephaestus conversation in a workspace. Hephaestus is for the workspace's own members: instance-admin elevation
 * gives no place in it, and a conversation, message or turn of another member is not found.
 *
 * <p>Every read names the scope epoch it read in ({@link ConversationScopeEpoch#HEADER}). The epoch is read before the rows, in the
 * same transaction, so a read never names a newer scope than the rows it returns: the app drops a response of an older
 * scope, and a late response cannot show withdrawn messages again.
 */
@ConversationRoute
@ConditionalOnProperty(name = "hephaestus.runtime.url", havingValue = "false", matchIfMissing = true)
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/conversation")
@Tag(name = "Conversation", description = "The developer's conversation with Hephaestus")
@PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
@RequiredArgsConstructor
public class ConversationController {

    private static final String SCOPE_EPOCH_READ = "The conversation tree epoch that this read read in";

    private final ConversationTimeline timeline;
    private final ConversationService conversations;
    private final ConversationDeletions deletions;
    private final ConversationRequestScope scope;

    @GetMapping
    @Operation(summary = "The developer's conversation: what runs now, its threads and how far it reached")
    @ApiResponse(
            responseCode = "200",
            description = "The conversation",
            headers =
                    @Header(
                            name = ConversationScopeEpoch.HEADER,
                            description = SCOPE_EPOCH_READ,
                            schema = @Schema(type = "integer", format = "int64")))
    public ResponseEntity<ConversationDTO> getConversation(WorkspaceContext workspace) {
        return scope.read(account -> {
            ConversationDTO conversation = timeline.conversation(workspace.id(), account);
            return inScope(conversation.scopeEpoch(), conversation);
        });
    }

    @RecentSignInExempt(reason = "removes the person's own conversation and changes no access")
    @DeleteMapping
    @Operation(
            summary = "Delete the developer's whole conversation in this workspace",
            description = "Erases every message of the conversation and its threads, every summary that read them, and "
                    + "every answer that Hephaestus derived from them. A question Hephaestus has not answered yet is not "
                    + "answered. The developer's messages stay in Slack. An answer that Hephaestus posted there less than 24 hours "
                    + "ago is deleted. "
                    + "Deleting an empty conversation changes nothing.")
    @ApiResponse(
            responseCode = "204",
            description = "The conversation is deleted",
            headers =
                    @Header(
                            name = ConversationScopeEpoch.HEADER,
                            description = "The current conversation tree epoch after the deletion",
                            schema = @Schema(type = "integer", format = "int64")))
    public ResponseEntity<Void> deleteConversation(WorkspaceContext workspace) {
        return scope.write(account -> {
            deletions.delete(workspace.id(), account);
            return ResponseEntity.noContent()
                    .header(ConversationScopeEpoch.HEADER, Long.toString(timeline.scopeEpoch(workspace.id(), account)))
                    .build();
        });
    }

    @PutMapping("/read")
    @Operation(
            summary = "Mark the conversation read",
            description = "Records how far the developer read, for every device. The marker keeps the latest time:"
                    + " an earlier one changes nothing.")
    @ApiResponse(responseCode = "200", description = "The marker after the request: this time or a later one")
    public ConversationReadDTO markConversationRead(
            WorkspaceContext workspace, @Valid @RequestBody ConversationReadRequestDTO request) {
        return scope.write(
                account -> new ConversationReadDTO(conversations.markRead(workspace.id(), account, request.at()), 0));
    }

    @GetMapping("/entries")
    @Operation(summary = "A page of top-level messages, oldest first; pass nextCursor as cursor for older ones")
    @ApiResponse(
            responseCode = "200",
            description = "The page",
            headers =
                    @Header(
                            name = ConversationScopeEpoch.HEADER,
                            description = SCOPE_EPOCH_READ,
                            schema = @Schema(type = "integer", format = "int64")))
    public ResponseEntity<CursorPageDTO<ConversationEntryDTO>> listConversationEntries(
            WorkspaceContext workspace,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "" + ConversationTimeline.DEFAULT_PAGE) int size) {
        var page = scope.read(account -> new InScope<>(
                timeline.scopeEpoch(workspace.id(), account), timeline.entries(workspace.id(), account, cursor, size)));
        return inScope(page.epoch(), scope.withOpenWork(workspace.id(), page.body()));
    }

    @GetMapping("/entries/{entryId}/thread")
    @Operation(summary = "The thread on a top-level message: the message and a page of replies, oldest first")
    @ApiResponse(
            responseCode = "200",
            description = "The thread; a message without replies has no conversation",
            headers =
                    @Header(
                            name = ConversationScopeEpoch.HEADER,
                            description = SCOPE_EPOCH_READ,
                            schema = @Schema(type = "integer", format = "int64")))
    @ApiResponse(
            responseCode = "404",
            description = "No top-level message of the developer has this id",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<ConversationThreadDTO> getConversationThread(
            WorkspaceContext workspace,
            @PathVariable UUID entryId,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "" + ConversationTimeline.DEFAULT_PAGE) int size) {
        var thread = scope.read(account -> new InScope<>(
                timeline.scopeEpoch(workspace.id(), account),
                timeline.thread(workspace.id(), account, entryId, cursor, size)));
        return inScope(thread.epoch(), scope.withOpenWork(workspace.id(), thread.body()));
    }

    /** What one transaction read, with the epoch that it read in. */
    private record InScope<T>(long epoch, T body) {}

    private static <T> ResponseEntity<T> inScope(long scopeEpoch, T body) {
        return ResponseEntity.ok()
                .header(ConversationScopeEpoch.HEADER, Long.toString(scopeEpoch))
                .body(body);
    }
}
