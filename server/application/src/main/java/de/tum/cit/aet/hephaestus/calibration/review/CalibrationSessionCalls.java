package de.tum.cit.aet.hephaestus.calibration.review;

import de.tum.cit.aet.hephaestus.aimodels.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.calibration.review.dto.CalibrationDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The calls of a calibration session to its object in the runtime. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
class CalibrationSessionCalls {
    private final RuntimeClient client;
    private final JsonMapper json;
    private final Clock clock;

    private JsonNode post(String op, CalibrationSession row, String key, JsonNode body) {
        var reply = client.post(
                op,
                row.getWorkspaceId(),
                "calibration:" + row.getId(),
                "account:" + row.getAccountId(),
                1,
                "OPERATIONAL",
                key,
                body);
        if (!reply.path("ok").asBoolean(false)) throw new IllegalArgumentException("conflict");
        return reply.required("value");
    }

    void event(CalibrationSession row, String kind, @Nullable String text, UUID key) {
        var body = json.createObjectNode();
        body.putObject("to").put("kind", "calibration").put("id", row.getId().toString());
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

    /** The session as the runtime holds it. */
    record Inspected(String state, long position, List<CalibrationDTO.MessageDTO> messages) {}

    Inspected inspect(CalibrationSession row) {
        var body = json.createObjectNode().put("after", 0);
        body.putObject("owner").put("kind", "calibration").put("id", row.getId().toString());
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
