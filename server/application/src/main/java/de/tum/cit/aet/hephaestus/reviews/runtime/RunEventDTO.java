package de.tum.cit.aet.hephaestus.reviews.runtime;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

public record RunEventDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long position,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NonNull
        String kind,

        @Nullable String node,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NonNull
        List<String> path,

        @Nullable Integer attempt,
        @Nullable Instant at,
        @Nullable String state,
        @Nullable String reason,
        @Nullable Instant until,
        @Nullable String detailId,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NonNull
        List<String> ids,

        @Nullable String sourceRun,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NonNull
        List<String> sourcePath,

        @Nullable String childRun,
        @Nullable String operation,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NonNull
        List<RunAttemptDTO> attempts,

        @Nullable Map<String, Integer> counts) {
    static RunEventDTO of(RunEvent row, List<RunAttemptDTO> attempts) {
        var event = row.getEvent();
        var value = event.has("progress") ? event.path("progress") : event;
        var counts = value.path("counts");
        var calls = strings(value, "calls");
        return new RunEventDTO(
                row.getPosition(),
                event.path("kind").asString(),
                text(value, "node"),
                strings(value, "path"),
                value.has("attempt") ? value.path("attempt").asInt() : null,
                time(value, "at"),
                text(value, "state"),
                value.has("why")
                        ? text(value, "why")
                        : value.has("decision") ? text(value, "decision") : text(value, "reason"),
                time(value, "until"),
                text(value.path("detail"), "id"),
                strings(value, "ids"),
                text(value, "sourceRun"),
                strings(value, "sourcePath"),
                text(value, "childRun"),
                text(value, "operation"),
                attempts.stream().filter(a -> calls.contains(a.call())).toList(),
                counts.isObject()
                        ? Map.of(
                                "expected",
                                counts.path("expected").asInt(),
                                "finished",
                                counts.path("finished").asInt(),
                                "failed",
                                counts.path("failed").asInt(),
                                "blocked",
                                counts.path("blocked").asInt(),
                                "canceled",
                                counts.path("canceled").asInt())
                        : null);
    }

    private static @Nullable String text(JsonNode node, String key) {
        return node.path(key).isString() ? node.path(key).asString() : null;
    }

    private static @Nullable Instant time(JsonNode node, String key) {
        String value = text(node, key);
        return value == null ? null : Instant.parse(value);
    }

    private static List<String> strings(JsonNode node, String key) {
        return node.path(key).valueStream().map(n -> n.asString()).toList();
    }
}
