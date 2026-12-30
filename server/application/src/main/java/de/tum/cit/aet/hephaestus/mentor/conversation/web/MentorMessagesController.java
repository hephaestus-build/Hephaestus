package de.tum.cit.aet.hephaestus.mentor.conversation.web;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimitExempt;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationAgentProperties;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationDeletions;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntry;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationReadDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationThreadDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTimeline;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.ConversationScopeEpoch;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorOperations;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.AssessmentPort;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Hidden;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.io.IOException;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.StreamSupport;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.concurrent.DelegatingSecurityContextRunnable;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@ConversationRoute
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

    private final ConversationRequestScope scope;
    private final ConversationTimeline history;
    private final ConversationEntryService entries;
    private final ConversationDeletions deletions;
    private final AssessmentPort assessments;

    private ObjectNode query(String section) {
        return json.createObjectNode().put("op", "timeline").put("section", section);
    }

    private JsonNode find(long workspace, String section, UUID id) {
        var value = operations.inspect(workspace, query(section).put("id", id.toString()));
        if (value.isNull()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return value;
    }

    private static <T> ResponseEntity<T> scoped(JsonNode value, T body) {
        return ResponseEntity.ok()
                .header(
                        ConversationScopeEpoch.POSITION_HEADER,
                        value.required("position").asString())
                .header(
                        ConversationScopeEpoch.HEADER,
                        value.required("scopeEpoch").asString())
                .body(body);
    }

    private ResponseEntity<Void> removed(WorkspaceContext workspace) {
        var snapshot = operations.inspect(workspace.id(), query("snapshot"));
        return ResponseEntity.noContent()
                .header(
                        ConversationScopeEpoch.POSITION_HEADER,
                        snapshot.required("position").asString())
                .header(
                        ConversationScopeEpoch.HEADER,
                        snapshot.required("scopeEpoch").asString())
                .build();
    }

    private ObjectNode pageQuery(String section, @Nullable String cursor, int size) {
        var query = query(section).put("size", Math.clamp(size, 1, ConversationTimeline.MAX_PAGE));
        if (cursor != null) query.put("before", MentorOperations.position(cursor));
        return query;
    }

    private ConversationEntryDTO entry(long workspace, JsonNode raw) {
        var row = (ObjectNode) raw.deepCopy();
        boolean imported = row.path("imported").asBoolean(false);
        row.remove("imported");
        row.remove("room");
        row.remove("nativeId");
        var result = row.get("result");
        row.remove("result");
        row.remove("scopeEpoch");
        if (imported && !row.path("deleted").asBoolean(false)) {
            // The original basis and tool-call records still control which sources and links the owner may open.
            var previous = scope.read(account -> history.liveEntry(
                            workspace,
                            account,
                            UUID.fromString(row.required("id").asString())))
                    .orElse(null);
            if (previous == null || previous.deleted()) {
                row.put("deleted", true).put("text", "");
            } else {
                row.put("text", previous.text());
                row.set("links", json.valueToTree(previous.links()));
                row.set("used", json.valueToTree(previous.used()));
                row.set("turnStatus", json.valueToTree(previous.turnStatus()));
                row.put("turnError", previous.turnError());
                row.set("slackDelivery", json.valueToTree(previous.slackDelivery()));
            }
        }
        if (result != null && !result.isNull()) {
            UUID id = UUID.fromString(result.asString());
            var observation = scope.read(account -> assessments.observation(workspace, account, id));
            var link = row.putArray("links")
                    .addObject()
                    .put("kind", "RESULT")
                    .put("id", id.toString())
                    .put("available", observation.isPresent());
            observation.ifPresent(item -> link.put("practiceSlug", item.practiceSlug())
                    .put("itemId", item.itemId())
                    .put("text", row.required("text").asString()));
            if (observation.isEmpty()) row.put("text", "");
            row.withObject("used")
                    .putArray("refs")
                    .addObject()
                    .put("kind", "OBSERVATION")
                    .put("available", observation.isPresent());
        }
        return json.treeToValue(row, ConversationEntryDTO.class);
    }

    private CursorPageDTO<ConversationEntryDTO> page(long workspace, JsonNode data) {
        return new CursorPageDTO<>(
                StreamSupport.stream(data.required("content").spliterator(), false)
                        .map(row -> entry(workspace, row))
                        .toList(),
                data.path("nextCursor").asString(null));
    }

    @GetMapping
    public ResponseEntity<ConversationDTO> getConversation(
            WorkspaceContext workspace, @RequestParam(defaultValue = "main") String conversation) {
        var snapshot = operations.inspect(workspace.id(), query("snapshot").put("conversation", conversation));
        return scoped(snapshot, json.treeToValue(snapshot, ConversationDTO.class));
    }

    @GetMapping("/entries")
    @ApiResponse(
            responseCode = "200",
            description = "The conversation page",
            headers = {
                @Header(
                        name = ConversationScopeEpoch.HEADER,
                        description = "The scope epoch of this page",
                        schema = @Schema(type = "integer", format = "int64")),
                @Header(
                        name = ConversationScopeEpoch.POSITION_HEADER,
                        description = "The Mentor session position at which the server read this page",
                        schema = @Schema(type = "integer", format = "int64"))
            })
    public ResponseEntity<CursorPageDTO<ConversationEntryDTO>> listConversationEntries(
            WorkspaceContext workspace,
            @RequestParam(defaultValue = "main") String conversation,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "" + ConversationTimeline.DEFAULT_PAGE) int size) {
        var result = operations.inspect(
                workspace.id(), pageQuery("page", cursor, size).put("conversation", conversation));
        return scoped(result, page(workspace.id(), result));
    }

    @GetMapping("/entries/{entryId}/thread")
    @ApiResponse(
            responseCode = "200",
            description = "The conversation page",
            headers = {
                @Header(
                        name = ConversationScopeEpoch.HEADER,
                        description = "The scope epoch of this page",
                        schema = @Schema(type = "integer", format = "int64")),
                @Header(
                        name = ConversationScopeEpoch.POSITION_HEADER,
                        description = "The Mentor session position at which the server read this page",
                        schema = @Schema(type = "integer", format = "int64"))
            })
    public ResponseEntity<ConversationThreadDTO> getConversationThread(
            WorkspaceContext workspace,
            @PathVariable UUID entryId,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "" + ConversationTimeline.DEFAULT_PAGE) int size) {
        var result = operations.inspect(
                workspace.id(), pageQuery("thread", cursor, size).put("id", entryId.toString()));
        if (result.isNull()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return scoped(
                result,
                new ConversationThreadDTO(
                        entry(workspace.id(), result.required("parent")),
                        result.hasNonNull("conversationId")
                                ? UUID.fromString(
                                        result.required("conversationId").asString())
                                : null,
                        page(workspace.id(), result.required("replies"))));
    }

    @PostMapping("/turns")
    @RateLimited(RateLimit.CONVERSATION_TURNS)
    @Operation(
            summary = "Ask Hephaestus",
            description = "Stores the question before anything is shown and queues a turn. A question while Hephaestus "
                    + "answers waits as a follow-up. Repeating a requestId with the same text and attachments "
                    + "returns the first submission. The same requestId with other text or attachments is refused.")
    @ApiResponse(responseCode = "200", description = "The stored question and its turn")
    @ApiResponse(
            responseCode = "400",
            description =
                    "The request is not valid, such as blank text or a character that cannot be stored. Nothing is stored. "
                            + "A field that breaks a rule is named in errors.",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description =
                    "Hephaestus declines the developer (conversation-refused), too many follow-ups wait, the requestId was "
                            + "used for a message with other text or attachments, the parent cannot have a "
                            + "thread, or something attached is not available to the developer now "
                            + "(conversation-rejected)",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<ConversationSubmissionDTO> submitConversationTurn(
            WorkspaceContext workspace,
            @RequestParam(defaultValue = "main") String conversation,
            @Valid @RequestBody ConversationTurnRequestDTO request) {
        if (request.text().length() > properties.maxPromptChars())
            throw new InvalidInputException("Your message is too long.");
        var cause = operations.cause(request.requestId().toString());
        var parent = request.parentEntryId();
        var message = operations.message(cause, parent == null ? conversation : "thread:" + parent, request.text());
        if (parent != null) message.put("replyTo", parent.toString());
        if (request.pageContext() != null) message.put("pageContext", request.pageContext());
        var event = json.createObjectNode().put("kind", "message");
        event.set("message", message);
        operations.change(workspace.id(), cause, event);
        var submission = find(workspace.id(), "submission", request.requestId());
        return scoped(
                submission.required("turn"),
                new ConversationSubmissionDTO(
                        turn(submission.required("turn")), entry(workspace.id(), submission.required("question"))));
    }

    private ConversationTurnDTO turn(JsonNode raw) {
        var value = (ObjectNode) raw.deepCopy();
        value.remove("room");
        return json.treeToValue(value, ConversationTurnDTO.class);
    }

    @PatchMapping("/turns/{turnId}/status")
    @Operation(
            summary = "Stop a turn",
            description =
                    "A queued turn never runs and keeps its question. A running turn keeps what Hephaestus already "
                            + "wrote. Stopping an ended turn changes nothing. A turn asked in Slack can be stopped here.")
    public ResponseEntity<ConversationTurnDTO> updateConversationTurnStatus(
            WorkspaceContext workspace,
            @PathVariable UUID turnId,
            @Valid @RequestBody ConversationTurnStatusRequestDTO request) {
        if (request.status() != ConversationTurn.Status.STOPPED)
            throw new InvalidInputException("You can only stop a turn.");
        var row = find(workspace.id(), "turn", turnId);
        var current = turn(row);
        if (current.status().isTerminal()) return scoped(row, current);
        var cause = operations.cause(UUID.randomUUID().toString());
        var event = json.createObjectNode().put("kind", "stop");
        event.putObject("target").put("turn", turnId.toString());
        event.set("message", operations.message(cause, row.required("room").asString(), "Stop"));
        operations.change(workspace.id(), cause, event);
        var updated = find(workspace.id(), "turn", turnId);
        return scoped(updated, turn(updated));
    }

    @PutMapping("/read")
    public ResponseEntity<ConversationReadDTO> markConversationRead(
            WorkspaceContext workspace,
            @RequestParam(defaultValue = "main") String conversation,
            @Valid @RequestBody ConversationReadRequestDTO read) {
        mark(workspace.id(), conversation, "at:" + read.at(), "read");
        var snapshot = operations.inspect(workspace.id(), query("snapshot").put("conversation", conversation));
        return scoped(snapshot, readMarker(json.treeToValue(snapshot, ConversationDTO.class)));
    }

    private static ConversationReadDTO readMarker(ConversationDTO snapshot) {
        return new ConversationReadDTO(snapshot.lastReadAt(), snapshot.position());
    }

    private void mark(long workspace, String room, String message, String op) {
        operations.change(
                workspace,
                json.createObjectNode()
                        .put("kind", "mark")
                        .put("conversation", room)
                        .put("message", message)
                        .put("op", op));
    }

    private void change(long workspace, UUID entryId, String op) {
        var row = find(workspace, "entry", entryId);
        if (row.path("imported").asBoolean(false) && op.equals("erase")) {
            scope.write(account -> {
                history.requireOwnedEntry(workspace, account, entryId);
                entries.deleteMessage(workspace, entryId);
                return null;
            });
        }
        mark(
                workspace,
                row.required("room").asString(),
                row.required("nativeId").asString(),
                op);
    }

    @PutMapping("/entries/{entryId}/vote")
    public ResponseEntity<ConversationEntryDTO> setConversationVote(
            WorkspaceContext workspace,
            @PathVariable UUID entryId,
            @Valid @RequestBody ConversationVoteRequestDTO request) {
        change(workspace.id(), entryId, request.vote() == ConversationEntry.Vote.HELPFUL ? "up" : "down");
        var value = find(workspace.id(), "entry", entryId);
        return scoped(value, entry(workspace.id(), value));
    }

    @DeleteMapping("/entries/{entryId}/vote")
    @RecentSignInExempt(reason = "Clears a personal rating")
    public ResponseEntity<ConversationEntryDTO> clearConversationVote(
            WorkspaceContext workspace, @PathVariable UUID entryId) {
        change(workspace.id(), entryId, "clearVote");
        var value = find(workspace.id(), "entry", entryId);
        return scoped(value, entry(workspace.id(), value));
    }

    @DeleteMapping("/entries/{entryId}")
    @RecentSignInExempt(reason = "Removes a personal message")
    public ResponseEntity<Void> deleteConversationEntry(WorkspaceContext workspace, @PathVariable UUID entryId) {
        change(workspace.id(), entryId, "erase");
        return removed(workspace);
    }

    @DeleteMapping
    @RecentSignInExempt(reason = "Removes a personal conversation")
    public ResponseEntity<Void> deleteConversation(
            WorkspaceContext workspace, @RequestParam(defaultValue = "main") String conversation) {
        if (conversation.equals("main"))
            scope.write(account -> {
                deletions.delete(workspace.id(), account);
                return null;
            });
        var event = json.createObjectNode().put("kind", "conversation").put("op", "erase");
        event.putObject("conversation").put("kind", "app").put("id", conversation);
        operations.change(workspace.id(), event);
        return removed(workspace);
    }

    @Hidden
    @GetMapping(value = "/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @RateLimitExempt(reason = "Reads committed messages without requesting a model")
    public SseEmitter streamConversationEvents(
            WorkspaceContext workspace,
            HttpServletResponse response,
            @RequestParam(defaultValue = "main") String conversation) {
        long account = MentorOperations.account(), ws = workspace.id();
        var initial = operations.inspect(ws, query("snapshot").put("conversation", conversation));
        response.setHeader(
                ConversationScopeEpoch.HEADER, initial.required("scopeEpoch").asString());
        response.setHeader(
                ConversationScopeEpoch.POSITION_HEADER,
                initial.required("position").asString());
        response.setHeader("Cache-Control", "no-cache");
        response.setHeader("X-Accel-Buffering", "no");
        var emitter = new ConversationEventEmitter(response);
        var closed = new AtomicBoolean();
        emitter.onCompletion(() -> closed.set(true));
        emitter.onTimeout(() -> closed.set(true));
        Thread.startVirtualThread(new DelegatingSecurityContextRunnable(() -> {
            try {
                if (!emitter.awaitInstalled(Duration.ofSeconds(5))) {
                    emitter.complete();
                    return;
                }
                long after = -1;
                while (!closed.get()) {
                    var request = query("changes").put("conversation", conversation);
                    if (after >= 0) request.put("after", after);
                    var body = MentorOperations.owner(account, "owner");
                    body.set("query", request);
                    var data = operations
                            .request(ws, account, "inspect", UUID.randomUUID().toString(), body)
                            .required("page")
                            .required("value");
                    long next = data.required("position").longValue();
                    if (next != after) {

                        var snapshot = json.treeToValue(data.required("snapshot"), ConversationDTO.class);
                        emitter.send(SseEmitter.event()
                                .name("snapshot")
                                .data(json.writeValueAsString(snapshot))
                                .build());
                        for (var changed : data.required("turns"))
                            emitter.send(SseEmitter.event()
                                    .name("turn")
                                    .data(json.writeValueAsString(turn(changed)))
                                    .build());
                        for (var changed : data.required("entries"))
                            emitter.send(SseEmitter.event()
                                    .name("entry")
                                    .data(json.writeValueAsString(entry(ws, changed)))
                                    .build());
                        emitter.send(SseEmitter.event()
                                .name("read")
                                .data(json.writeValueAsString(readMarker(snapshot)))
                                .build());
                        after = next;
                    }
                    Thread.sleep(1000);
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                emitter.complete();
            } catch (IOException | RuntimeException failure) {
                emitter.completeWithError(failure);
            }
        }));
        return emitter;
    }
}
