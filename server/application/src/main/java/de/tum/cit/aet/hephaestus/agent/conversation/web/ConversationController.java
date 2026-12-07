package de.tum.cit.aet.hephaestus.agent.conversation.web;

import de.tum.cit.aet.hephaestus.conversation.ConversationDTO;
import de.tum.cit.aet.hephaestus.conversation.ConversationEntryDTO;
import de.tum.cit.aet.hephaestus.conversation.ConversationReadDTO;
import de.tum.cit.aet.hephaestus.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.conversation.ConversationThreadDTO;
import de.tum.cit.aet.hephaestus.conversation.ConversationTimeline;
import de.tum.cit.aet.hephaestus.core.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.core.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.workspace.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspace.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspace.context.WorkspaceScopedController;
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
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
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
import org.springframework.web.server.ResponseStatusException;

/**
 * The developer's Hephaestus conversation in a workspace. Hephaestus is for the workspace's own members: instance-admin elevation
 * gives no place in it, and a conversation, message or turn of another member is not found.
 *
 * <p>Every read names the scope epoch it read in ({@link #SCOPE_EPOCH_HEADER}). The epoch is read before the rows, in the
 * same transaction, so a read never names a newer scope than the rows it returns: the app drops a response of an older
 * scope, and a late response cannot show withdrawn messages again.
 */
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/conversation")
@Tag(name = "Conversation", description = "The developer's conversation with Hephaestus")
@PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
@RequiredArgsConstructor
public class ConversationController {

    public static final String SCOPE_EPOCH_HEADER = "X-Conversation-Scope-Epoch";

    private static final String SCOPE_EPOCH_READ = "The conversation tree epoch that this read read in";

    private final ConversationTimeline timeline;
    private final ConversationService conversations;
    private final ConversationRequestScope scope;
    private final WorkspaceConversationDeletion deletion;
    private final ConversationCapabilities capabilities;

    @RecentSignInExempt(reason = "removes the person's own conversation and changes no access")
    @DeleteMapping
    @Operation(
            summary = "Delete your conversation in this workspace",
            description = "Erases every message in it and its threads, with every entry Hephaestus derived from them. "
                    + "A question Hephaestus has not answered yet is not answered. Deleting a conversation that has "
                    + "nothing in it changes nothing.")
    @ApiResponse(responseCode = "204", description = "The conversation is deleted")
    @ApiResponse(
            responseCode = "404",
            description = "Deleting a conversation is off on this server",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "503",
            description = "Hephaestus is busy with this conversation (conversation-busy)",
            headers =
                    @Header(
                            name = HttpHeaders.RETRY_AFTER,
                            description = "Seconds to wait before trying again",
                            required = true,
                            schema = @Schema(type = "integer")))
    public ResponseEntity<Void> deleteConversation(WorkspaceContext workspace) {
        long workspaceId = workspace.id();
        if (!capabilities.canDeleteConversation(workspaceId)) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return scope.write(account -> {
            deletion.delete(workspaceId, account);
            return ResponseEntity.noContent().build();
        });
    }

    @GetMapping
    @Operation(summary = "The developer's conversation: what runs now, its threads and how far it reached")
    @ApiResponse(
            responseCode = "200",
            description = "The conversation",
            headers =
                    @Header(
                            name = SCOPE_EPOCH_HEADER,
                            description = SCOPE_EPOCH_READ,
                            schema = @Schema(type = "integer", format = "int64")))
    public ResponseEntity<ConversationDTO> getConversation(WorkspaceContext workspace) {
        long workspaceId = workspace.id();
        return scope.read(account -> {
            ConversationDTO conversation = timeline.conversation(
                    workspaceId,
                    account,
                    capabilities.canAsk(workspaceId),
                    capabilities.canDeleteConversation(workspaceId));
            return inScope(conversation.scopeEpoch(), conversation);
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
                account -> new ConversationReadDTO(conversations.markRead(workspace.id(), account, request.at())));
    }

    @GetMapping("/entries")
    @Operation(summary = "A page of top-level messages, oldest first; pass nextCursor as cursor for older ones")
    @ApiResponse(
            responseCode = "200",
            description = "The page",
            headers =
                    @Header(
                            name = SCOPE_EPOCH_HEADER,
                            description = SCOPE_EPOCH_READ,
                            schema = @Schema(type = "integer", format = "int64")))
    public ResponseEntity<CursorPageDTO<ConversationEntryDTO>> listConversationEntries(
            WorkspaceContext workspace,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "" + ConversationTimeline.DEFAULT_PAGE) int size) {
        return scope.read(account -> {
            long scopeEpoch = timeline.scopeEpoch(workspace.id(), account);
            return inScope(scopeEpoch, timeline.entries(workspace.id(), account, cursor, size));
        });
    }

    @GetMapping("/entries/{entryId}/thread")
    @Operation(summary = "The thread on a top-level message: the message and a page of replies, oldest first")
    @ApiResponse(
            responseCode = "200",
            description = "The thread; a message without replies has no conversation",
            headers =
                    @Header(
                            name = SCOPE_EPOCH_HEADER,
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
        return scope.read(account -> {
            long scopeEpoch = timeline.scopeEpoch(workspace.id(), account);
            return inScope(scopeEpoch, timeline.thread(workspace.id(), account, entryId, cursor, size));
        });
    }

    private static <T> ResponseEntity<T> inScope(long scopeEpoch, T body) {
        return ResponseEntity.ok()
                .header(SCOPE_EPOCH_HEADER, Long.toString(scopeEpoch))
                .body(body);
    }
}
