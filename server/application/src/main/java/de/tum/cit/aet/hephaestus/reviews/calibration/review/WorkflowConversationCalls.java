package de.tum.cit.aet.hephaestus.reviews.calibration.review;

import de.tum.cit.aet.hephaestus.ai.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.calibration.review.dto.CalibrationDTO;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The calls of a workflow conversation to its object in the runtime. */
@Component
@ConditionalOnServerRole
@ConditionalOnAgentRuntime
@RequiredArgsConstructor
class WorkflowConversationCalls {
    private final RuntimeClient client;
    private final JsonMapper json;
    private final Clock clock;

    private JsonNode post(String op, WorkflowConversation row, String key, JsonNode body) {
        var reply = client.post(
                op, row.getWorkspaceId(), "calibration:" + row.getId(), "account:" + row.getAccountId(), key, body);
        if (!reply.path("ok").asBoolean(false)) throw new IllegalArgumentException("conflict");
        return reply.required("value");
    }

    void event(WorkflowConversation row, String kind, @Nullable String text, UUID key) {
        var body = json.createObjectNode();
        body.putObject("to").put("kind", "case").put("id", row.getId().toString());
        body.putObject("cause")
                .put("id", key.toString())
                .put("source", "admin")
                .put("at", clock.instant().toString());
        var event = body.putObject("event").put("kind", kind);
        if (text != null) event.put("text", text);
        if (kind.equals("open")) {
            event.put("workflow", row.getWorkflowKey());
            if (row.getCaseId() != null) event.put("caseId", String.valueOf(row.getCaseId()));
            if (row.getSourceRun() != null) event.put("sourceRun", String.valueOf(row.getSourceRun()));
        }
        post("event", row, key.toString(), body);
    }

    /** The conversation as the runtime holds it. */
    record Inspected(String state, long position, List<CalibrationDTO.MessageDTO> messages) {}

    Inspected inspect(WorkflowConversation row) {
        var body = json.createObjectNode().put("after", 0);
        body.putObject("owner").put("kind", "case").put("id", row.getId().toString());
        var response = post("inspect", row, row.getId().toString(), body);
        return new Inspected(
                response.required("state").asString(),
                response.required("position").asLong(),
                response.required("messages")
                        .valueStream()
                        .map(n -> json.treeToValue(n, CalibrationDTO.MessageDTO.class))
                        .toList());
    }
}
