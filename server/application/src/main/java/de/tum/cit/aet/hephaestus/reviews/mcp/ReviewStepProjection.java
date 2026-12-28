package de.tum.cit.aet.hephaestus.reviews.mcp;

import de.tum.cit.aet.hephaestus.accounts.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTools;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepKind;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepReason;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewStepContents;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewStepDTO;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * One step under ADR 0110 § Data contract: words of the workflow and of the practice, codes and times. The loop
 * key, the output and the error can quote the work, so no tool returns them.
 */
record ReviewStepProjection(
        String id,
        String jobId,
        int attempt,
        String path,
        String name,
        String kind,
        @Nullable String practiceSlug,
        @Nullable String practiceName,
        String state,
        @Nullable String reasonCode,
        String startedAt,
        @Nullable String endedAt,
        String contents) {

    static final String SCHEMA = """
            {"type": "object", "additionalProperties": false,
             "required": ["id", "jobId", "attempt", "path", "name", "kind", "practiceSlug", "practiceName", "state", "reasonCode", "startedAt", "endedAt", "contents"],
             "properties": {"id": {"type": "string"}, "jobId": {"type": "string"},
            "attempt": {"type": "integer", "description": "The last attempt of the job that ran the step, counted from 0"},
            "path": {"type": "string", "description": "The place in the workflow. A run of a workflow and a round of a loop have a number in brackets, counted over the steps of the review"},
            "name": {"type": "string"}, "kind": {"type": "string", "enum": [%s]},
            "practiceSlug": {"type": ["string", "null"], "description": "The practice of the review that the step checks. Null for every other step"},
            "practiceName": {"type": ["string", "null"]},
            "state": {"type": "string", "enum": [%s], "description": "INTERRUPTED: its attempt ended first. CANCELLED: its job was cancelled"},
            "reasonCode": {"type": ["string", "null"], "enum": [%s, null], "description": "Why the step failed, in the words of the program. Null unless state is FAILED"},
            "startedAt": {"type": "string"},
            "endedAt": {"type": ["string", "null"], "description": "Null while the step runs, and if its attempt ended first"},
            "contents": {"type": "string", "enum": [%s], "description": "The contents are the output, the error and what a round is about; no tool returns them. STORED: there is at least one. EXPIRED: they were deleted. NONE: the step stored none. UNAVAILABLE: the work may not be read now"}}}
            """.formatted(
                    names(ReviewStepKind.values()),
                    names(ReviewStepView.State.values()),
                    names(ReviewStepReason.values()),
                    names(ReviewStepContents.values()));

    static ReviewStepProjection of(ReviewStepDTO step) {
        var reason = step.reason();
        var practice = step.practice();
        return new ReviewStepProjection(
                step.id().toString(),
                step.jobId().toString(),
                step.attempt(),
                step.path(),
                step.name(),
                step.kind().name(),
                practice == null ? null : practice.slug(),
                practice == null ? null : practice.name(),
                step.state().name(),
                reason == null ? null : reason.name(),
                step.startedAt().toString(),
                McpTool.time(step.endedAt()),
                step.contents().name());
    }

    static UUID id(Map<String, Object> arguments, String name) {
        try {
            return UUID.fromString(McpTools.requiredString(arguments, name));
        } catch (IllegalArgumentException malformed) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "The argument " + name + " is not an id.", malformed);
        }
    }

    private static String names(Enum<?>[] values) {
        return Arrays.stream(values).map(value -> '"' + value.name() + '"').collect(Collectors.joining(", "));
    }
}
