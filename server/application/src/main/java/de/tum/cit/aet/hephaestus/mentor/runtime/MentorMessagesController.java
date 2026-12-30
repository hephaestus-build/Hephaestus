package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimitExempt;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationAgentProperties;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntry;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.web.ConversationTurnRequestDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.web.ConversationTurnStatusRequestDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.web.ConversationVoteRequestDTO;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorOperations.MentorPositionDTO;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Hidden;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import java.util.stream.StreamSupport;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.ObjectMapper;

@WorkspaceScopedController
@TeamOnly
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequestMapping("/conversation")
@Tag(name = "Conversation")
@PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
@RequiredArgsConstructor
public class MentorMessagesController {
    private final MentorOperations operations;
    private final ConversationAgentProperties properties;
    private final ObjectMapper json;

    public record MentorMessageDTO(
            String nativeId,
            String revision,
            String sender,
            String at,
            String text,
            long position,
            @Nullable String replyTo,
            @Nullable String vote,
            boolean deleted) {}

    public record MentorConversationDTO(
            String id, long position, @Nullable String lastRead, List<String> turns) {}

    public record MentorReadDTO(String message) {}

    @GetMapping
    public MentorConversationDTO getConversation(
            WorkspaceContext workspace, @RequestParam(defaultValue = "main") String conversation) {
        return json.treeToValue(
                operations.inspect(
                        workspace.id(),
                        json.createObjectNode().put("op", "room").put("conversation", conversation)),
                MentorConversationDTO.class);
    }

    @GetMapping("/entries")
    public CursorPageDTO<MentorMessageDTO> listConversationEntries(
            WorkspaceContext workspace,
            @RequestParam(defaultValue = "main") String conversation,
            @RequestParam @Nullable String cursor,
            @RequestParam(defaultValue = "25") int size) {
        var query = json.createObjectNode()
                .put("op", "entries")
                .put("conversation", conversation)
                .put("size", size);
        if (cursor != null) query.put("cursor", cursor);
        var page = operations.inspect(workspace.id(), query);
        var content = StreamSupport.stream(page.required("content").spliterator(), false)
                .map(row -> json.treeToValue(row, MentorMessageDTO.class))
                .toList();
        return new CursorPageDTO<>(
                content,
                page.hasNonNull("nextCursor") ? page.required("nextCursor").asString() : null);
    }

    @GetMapping("/entries/{entryId}/thread")
    public CursorPageDTO<MentorMessageDTO> getConversationThread(
            WorkspaceContext workspace,
            @PathVariable String entryId,
            @RequestParam @Nullable String cursor,
            @RequestParam(defaultValue = "25") int size) {
        return listConversationEntries(workspace, "thread:" + entryId, cursor, size);
    }

    @PostMapping("/turns")
    @RateLimited(RateLimit.CONVERSATION_TURNS)
    public MentorPositionDTO submitConversationTurn(
            WorkspaceContext workspace,
            @RequestParam(defaultValue = "main") String conversation,
            @Valid @RequestBody ConversationTurnRequestDTO request) {
        if (request.text().length() > properties.maxPromptChars())
            throw new InvalidInputException("Your message is too long.");
        var cause = operations.cause(request.requestId().toString());
        var event = json.createObjectNode().put("kind", "message");
        var parent = request.parentEntryId();
        var msg = operations.message(cause, parent == null ? conversation : "thread:" + parent, request.text());
        if (parent != null) msg.put("replyTo", parent.toString());
        event.set("message", msg);
        return operations.change(workspace.id(), cause, event);
    }

    @PatchMapping("/turns/{turnId}/status")
    public MentorPositionDTO updateConversationTurnStatus(
            WorkspaceContext workspace,
            @PathVariable String turnId,
            @RequestParam(defaultValue = "main") String conversation,
            @Valid @RequestBody ConversationTurnStatusRequestDTO request) {
        if (request.status() != ConversationTurn.Status.STOPPED)
            throw new InvalidInputException("You can only stop a turn.");
        var cause = operations.cause(UUID.randomUUID().toString());
        var event = json.createObjectNode().put("kind", "stop");
        event.putObject("target").put("turn", turnId);
        event.set("message", operations.message(cause, conversation, "Stop"));
        return operations.change(workspace.id(), cause, event);
    }

    private MentorPositionDTO mark(long workspace, String conversation, String message, String action) {
        return operations.change(
                workspace,
                json.createObjectNode()
                        .put("kind", "mark")
                        .put("conversation", conversation)
                        .put("message", message)
                        .put("op", action));
    }

    @PutMapping("/read")
    public MentorPositionDTO markConversationRead(
            WorkspaceContext workspace,
            @RequestParam(defaultValue = "main") String conversation,
            @RequestBody MentorReadDTO read) {
        return mark(workspace.id(), conversation, read.message(), "read");
    }

    @PutMapping("/entries/{entryId}/vote")
    public MentorPositionDTO setConversationVote(
            WorkspaceContext workspace,
            @RequestParam(defaultValue = "main") String conversation,
            @PathVariable String entryId,
            @Valid @RequestBody ConversationVoteRequestDTO vote) {
        return mark(
                workspace.id(), conversation, entryId, vote.vote() == ConversationEntry.Vote.HELPFUL ? "up" : "down");
    }

    @DeleteMapping("/entries/{entryId}/vote")
    @RecentSignInExempt(reason = "Clears a personal rating")
    public MentorPositionDTO clearConversationVote(
            WorkspaceContext workspace,
            @RequestParam(defaultValue = "main") String conversation,
            @PathVariable String entryId) {
        return mark(workspace.id(), conversation, entryId, "clearVote");
    }

    @DeleteMapping("/entries/{entryId}")
    @RecentSignInExempt(reason = "Removes a personal message")
    public MentorPositionDTO deleteConversationEntry(
            WorkspaceContext workspace,
            @RequestParam(defaultValue = "main") String conversation,
            @PathVariable String entryId) {
        return mark(workspace.id(), conversation, entryId, "erase");
    }

    @DeleteMapping
    @RecentSignInExempt(reason = "Removes a personal conversation")
    public MentorPositionDTO deleteConversation(
            WorkspaceContext workspace, @RequestParam(defaultValue = "main") String conversation) {
        var event = json.createObjectNode().put("kind", "conversation").put("op", "erase");
        event.putObject("conversation").put("kind", "app").put("id", conversation);
        return operations.change(workspace.id(), event);
    }

    @Hidden
    @GetMapping(value = "/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @RateLimitExempt(reason = "Reads committed messages without requesting a model")
    public SseEmitter streamConversationEvents(
            WorkspaceContext workspace,
            @RequestParam(defaultValue = "main") String conversation,
            @RequestParam(defaultValue = "0") long after) {
        long account = MentorOperations.account();
        long workspaceId = workspace.id();
        var emitter = new SseEmitter(30000L);
        Thread.startVirtualThread(() -> {
            try {
                long position = after;
                for (int i = 0; i < 25; i++) {
                    var body = MentorOperations.owner(account, "owner")
                            .put("conversation", conversation)
                            .put("after", position);
                    var page = operations.request(workspaceId, account, "stream", Long.toString(position), body);
                    if ("available".equals(page.path("state").asString())) {
                        var frame = page.required("value");
                        position = frame.required("position").longValue();
                        emitter.send(SseEmitter.event()
                                .id(Long.toString(position))
                                .name("message")
                                .data(frame));
                    } else Thread.sleep(1000);
                }
                emitter.complete();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                emitter.complete();
            } catch (IOException | RuntimeException closed) {
                emitter.completeWithError(closed);
            }
        });
        return emitter;
    }
}
