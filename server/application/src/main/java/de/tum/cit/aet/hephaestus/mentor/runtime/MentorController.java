package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.accounts.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorCallbacks.ConnectedToolDTO;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorOperations.MentorPositionDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;
import java.util.stream.StreamSupport;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@WorkspaceScopedController
@TeamOnly
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@Tag(name = "Conversation")
@PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
@RequiredArgsConstructor
public class MentorController {
    private final MentorOperations operations;
    private final MentorCallbacks callbacks;
    private final ObjectMapper json;

    public record MentorRoomDTO(
            @NonNull String kind,
            @NonNull String id,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            boolean archived) {}

    public record MentorCauseDTO(
            @NonNull String source,
            @NonNull String id,
            @NonNull String at) {}

    public record MentorInstructionDTO(
            @NonNull String message, @NonNull String text) {}

    public record MentorTaskDTO(
            @NonNull String task,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long generation,

            @NonNull String source,
            @NonNull String revision,
            @NonNull String state,
            @NonNull MentorInstructionDTO latestInstruction,
            @NonNull MentorCauseDTO cause,
            @NonNull String conversation,
            @Nullable String summary,
            @Nullable String reason) {}

    public record MentorRepeatDTO(
            @NonNull String rule, @NonNull String zone) {}

    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    public record MentorTriggerDTO(
            @Nullable String at,
            @Nullable MentorRepeatDTO repeat,
            @Nullable String work,
            @Nullable String event) {}

    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    public record MentorStopDTO(
            @NonNull String kind, @Nullable String at) {}

    public record MentorAutomationDTO(
            @NonNull String id,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long version,

            @NonNull String instruction,
            @NonNull String conversation,
            @NonNull MentorTriggerDTO trigger,
            @NonNull MentorStopDTO stop,
            @NonNull String state) {}

    public record MentorActivityDTO(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long position,

            @NonNull String conversation,
            @NonNull String kind,
            @NonNull String state,
            @Nullable String reason,
            @Nullable String run,
            @Nullable String review,
            @NonNull MentorCauseDTO cause,
            @Nullable MentorTaskDTO task,
            @Nullable MentorAutomationDTO automation,
            @Nullable String decision,
            @Nullable String copy) {}

    public record MentorNoteDTO(
            @NonNull String id,
            @NonNull String revision,
            @NonNull String text) {}

    public record MentorMatchDTO(
            @NonNull MentorRoomDTO conversation,
            @NonNull String nativeId,
            @NonNull String revision,
            @NonNull String at,
            @Nullable UUID entryId,
            @Nullable UUID parentEntryId,
            @Nullable String roomId) {}

    public record MentorSearchDTO(
            @NonNull List<MentorMatchDTO> matches,
            @NonNull List<String> scope,
            @NonNull String coverage,
            @NonNull List<String> omitted,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long position,

            @Nullable String cursor) {}

    public record MentorNoteChangeDTO(
            @Nullable String expectedRevision,
            @NonNull @NotBlank String text) {}

    public record MentorTaskStartDTO(
            @NonNull @NotNull UUID requestId,
            @NonNull @NotBlank String source,
            @NonNull @NotBlank String revision,
            @NonNull @NotBlank String conversation,
            @NonNull @NotBlank String text) {}

    public record MentorTaskChangeDTO(
            @NonNull @NotNull UUID requestId,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long generation,

            @NonNull @NotBlank String conversation,
            @NonNull @NotBlank String text,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            boolean cancel) {}

    public record MentorRoomChangeDTO(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            boolean archived) {}

    private ObjectNode query(String op) {
        return json.createObjectNode().put("op", op);
    }

    private ObjectNode event(String kind) {
        return json.createObjectNode().put("kind", kind);
    }

    private <T> List<T> list(WorkspaceContext workspace, String op, Class<T> type) {
        var rows = operations.inspect(workspace.id(), query(op).put("after", 0));
        return StreamSupport.stream(rows.spliterator(), false)
                .map(value -> json.treeToValue(value, type))
                .toList();
    }

    @GetMapping("/conversations")
    public List<MentorRoomDTO> listConversations(WorkspaceContext workspace) {
        return list(workspace, "conversations", MentorRoomDTO.class);
    }

    @PostMapping("/conversations")
    public MentorRoomDTO openConversation(WorkspaceContext workspace, @RequestParam UUID requestId) {
        String id = requestId.toString();
        var action = event("conversation").put("op", "open");
        action.set("conversation", event("app").put("id", id));
        operations.change(workspace.id(), operations.cause(id), action);
        return new MentorRoomDTO("app", id, false);
    }

    @PatchMapping("/conversations/{id}")
    public MentorPositionDTO archiveOrReopen(
            WorkspaceContext workspace, @PathVariable String id, @RequestBody MentorRoomChangeDTO change) {
        var action = event("conversation").put("op", change.archived() ? "archive" : "reopen");
        action.set("conversation", event("app").put("id", id));
        return operations.change(workspace.id(), action);
    }

    @GetMapping("/conversations/search")
    public MentorSearchDTO searchMessages(
            WorkspaceContext workspace,
            @RequestParam String query,
            @RequestParam @Nullable String conversation,
            @RequestParam @Nullable String cursor) {
        var search = query("search").put("query", query);
        if (conversation != null) search.putArray("conversations").add(conversation);
        if (cursor != null) search.put("cursor", cursor);
        return json.treeToValue(operations.inspect(workspace.id(), search), MentorSearchDTO.class);
    }

    @GetMapping("/mentor/activity")
    public CursorPageDTO<MentorActivityDTO> getMentorActivity(
            WorkspaceContext workspace,
            @RequestParam(defaultValue = "0") long after,
            @RequestParam @Nullable String cursor) {
        var rows = operations.inspect(
                workspace.id(),
                query("activity").put("after", cursor == null ? after : MentorOperations.position(cursor)));
        var entries = StreamSupport.stream(rows.spliterator(), false)
                .limit(50)
                .map(row -> {
                    var value = (ObjectNode) row.deepCopy();
                    for (String field : List.of("status", "task", "automation")) {
                        var nested = row.path(field);
                        if (nested.has("state"))
                            value.put("state", nested.required("state").asString());
                        if (nested.has("reason"))
                            value.put("reason", nested.required("reason").asString());
                    }
                    return json.treeToValue(value, MentorActivityDTO.class);
                })
                .toList();
        return new CursorPageDTO<>(
                entries, rows.size() > 50 ? Long.toString(entries.getLast().position()) : null);
    }

    @GetMapping("/mentor/notes")
    public List<MentorNoteDTO> listNotes(WorkspaceContext workspace) {
        return list(workspace, "notes", MentorNoteDTO.class);
    }

    @PutMapping("/mentor/notes/{id}")
    public MentorPositionDTO saveNote(
            WorkspaceContext workspace, @PathVariable String id, @Valid @RequestBody MentorNoteChangeDTO note) {
        return operations.change(
                workspace.id(),
                event("note")
                        .put("id", id)
                        .put("expectedRevision", note.expectedRevision())
                        .put("text", note.text()));
    }

    @DeleteMapping("/mentor/notes/{id}")
    @RecentSignInExempt(reason = "Removes a personal note without changing access")
    public MentorPositionDTO removeNote(
            WorkspaceContext workspace, @PathVariable String id, @RequestParam String expectedRevision) {
        return operations.change(
                workspace.id(),
                event("note")
                        .put("id", id)
                        .put("expectedRevision", expectedRevision)
                        .putNull("text"));
    }

    @PostMapping("/mentor/tasks")
    public MentorPositionDTO startTask(WorkspaceContext workspace, @Valid @RequestBody MentorTaskStartDTO task) {
        String id = task.requestId().toString();
        var cause = operations.cause(id);
        var action = event("startTask");
        var instruction = action.putObject("instruction")
                .put("task", id)
                .put("generation", 1)
                .put("source", task.source())
                .put("revision", task.revision())
                .put("conversation", task.conversation());
        instruction.set("cause", cause);
        instruction.putObject("latestInstruction").put("message", id).put("text", task.text());
        return operations.change(workspace.id(), cause, action);
    }

    @PatchMapping("/mentor/tasks/{id}")
    public MentorPositionDTO steerOrCancelTask(
            WorkspaceContext workspace, @PathVariable String id, @Valid @RequestBody MentorTaskChangeDTO command) {
        var cause = operations.cause(command.requestId().toString());
        var action = event(command.cancel() ? "stop" : "correct");
        action.putObject("target").put("task", id).put("generation", command.generation());
        action.set("message", operations.message(cause, command.conversation(), command.text()));
        return operations.change(workspace.id(), cause, action);
    }

    @GetMapping("/mentor/automations")
    public List<MentorAutomationDTO> listAutomations(WorkspaceContext workspace) {
        return list(workspace, "automations", MentorAutomationDTO.class);
    }

    @PutMapping("/mentor/automations/{id}")
    public MentorPositionDTO saveOrChangeAutomation(
            WorkspaceContext workspace, @PathVariable String id, @RequestBody MentorAutomationDTO automation) {
        var action = event("editAutomation");
        if (automation.version() == 1) action.putNull("expectedVersion");
        else action.put("expectedVersion", automation.version() - 1);
        ObjectNode value = json.valueToTree(automation);
        value.put("id", id);
        action.set("value", value);
        return operations.change(workspace.id(), action);
    }

    @GetMapping("/mentor/tools")
    public List<ConnectedToolDTO> listConnectedTools(WorkspaceContext workspace) {
        return callbacks.tools(workspace.id());
    }
}
