package de.tum.cit.aet.hephaestus;

import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.util.FileSystemUtils;
import org.springframework.web.util.ContentCachingResponseWrapper;
import tools.jackson.databind.json.JsonMapper;

/** Keeps the failed recording, never the request headers, request bodies or model text. */
final class CourseTrace {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final ConcurrentLinkedQueue<String> calls = new ConcurrentLinkedQueue<>();
    private static final Map<String, String> SNAPSHOTS = Map.of(
            "moments",
                    "SELECT id,workspace_id,run_id,destination,cause_id,due_at,item_id,workflow_id,step,reached_by,delivered FROM agreed_moment",
            "plan",
                    "SELECT workspace_id,item_id,problem_id,state,held,owes,took_back,unsure,reason,delivered_at FROM feedback_plan",
            "actions",
                    "SELECT id,workspace_id,kind,operation,state,attempts,stop_reason,write_started_at,ended_at FROM agent_action",
            "intents",
                    "SELECT workspace_id,item_id,intent_key,by_session,kind,state,reason,settled_at FROM send_intent",
            "news",
                    "SELECT workspace_id,item_id,n,news_id,delivery_id,delivery->>'effect' AS effect,decided_at FROM item_news",
            "reviews", "SELECT id,workspace_id,status FROM review",
            "occasions", "SELECT workspace_id,name,state,reason FROM review_occasion");

    FilterRegistrationBean<Filter> callbacks() {
        Filter filter = (request, response, chain) -> {
            var http = (HttpServletRequest) request;
            var answer = new ContentCachingResponseWrapper((HttpServletResponse) response);
            var call = JSON.createObjectNode()
                    .put("at", Instant.now().toString())
                    .put("owner", http.getHeader("X-Runtime-Owner"))
                    .put("operation", http.getRequestURI());
            try {
                chain.doFilter(request, answer);
            } finally {
                call.put("finished", Instant.now().toString()).put("status", answer.getStatus());
                try {
                    var envelope = JSON.readTree(answer.getContentAsByteArray());
                    if (envelope != null) {
                        call.set("ok", envelope.path("ok"));
                        if (http.getRequestURI().equals("/internal/runtime/together")) {
                            // PlanJson gives a fixed reason for each point the session cannot say on the work.
                            var blocked = call.putArray("blocked");
                            for (var entry : envelope.findValues("entries")) {
                                for (var point : entry) {
                                    if (point.path("blocked").isString())
                                        blocked.add(point.path("blocked").asString());
                                }
                            }
                        }
                        for (var key : List.of(
                                "refusal",
                                "reason",
                                "state",
                                "status",
                                "recorded",
                                "accepted",
                                "found",
                                "decision",
                                "gap")) {
                            var field = envelope.has(key)
                                    ? envelope.path(key)
                                    : envelope.path("value").path(key);
                            if (field.isValueNode()) call.set(key, field);
                        }
                    }
                } catch (RuntimeException invalid) {
                    call.put("invalid", true);
                } finally {
                    calls.add(call.toString());
                    answer.copyBodyToResponse();
                }
            }
        };
        var registration = new FilterRegistrationBean<>(filter);
        registration.addUrlPatterns("/internal/runtime/*");
        return registration;
    }

    void save(Path root, String name, Path storage, JdbcTemplate jdbc) throws IOException, InterruptedException {
        var base = Files.createDirectories(root.resolve("server/application/build/course-failures"));
        var directory =
                Files.createTempDirectory(base, name + "-").toAbsolutePath().normalize();
        System.err.println("Course failure evidence in " + directory);
        Files.write(directory.resolve("callbacks.jsonl"), calls);
        FileSystemUtils.copyRecursively(storage, directory.resolve("workerd"));
        for (var snapshot : SNAPSHOTS.entrySet()) {
            var file = directory.resolve(snapshot.getKey() + ".jsonl");
            try {
                Files.write(
                        file,
                        jdbc.queryForList(
                                "SELECT row_to_json(s)::text FROM (" + snapshot.getValue() + ") s", String.class));
            } catch (RuntimeException failure) {
                Files.writeString(
                        file,
                        JSON.createObjectNode()
                                .put("error", failure.getClass().getName())
                                .toString());
            }
        }
        var turns = new ProcessBuilder("node", "runtime/test/course-turns.ts", directory.toString())
                .directory(root.toFile())
                .inheritIO()
                .start();
        if (!turns.waitFor(15, TimeUnit.SECONDS)) turns.destroyForcibly();
    }
}
