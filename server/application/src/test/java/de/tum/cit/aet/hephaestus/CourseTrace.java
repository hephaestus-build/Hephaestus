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

/** Only status and identifier snapshots go to CI. The failed workerd recording stays on the test host. */
final class CourseTrace {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final ConcurrentLinkedQueue<String> calls = new ConcurrentLinkedQueue<>();
    private static final Map<String, String> SNAPSHOTS = Map.ofEntries(
            Map.entry(
                    "deliveries",
                    "SELECT id,workspace_id,connection_id,state,attempt,received_at,available_at,leased_until,ended_at,error_class FROM provider_event"),
            Map.entry(
                    "events",
                    "SELECT id,workspace_id,item_id,name,occurred_at,recorded_at,pin_due_at,stop_reason FROM item_event"),
            Map.entry(
                    "assignments",
                    "SELECT workspace_id,review_id,run_id,queued_at,last_start_attempt_at,start_ack_at,ended_at,outcome FROM review_assignment"),
            Map.entry(
                    "moments",
                    "SELECT id,workspace_id,run_id,destination,cause_id,due_at,item_id,workflow_id,step,reached_by,delivered FROM agreed_moment"),
            Map.entry(
                    "plan",
                    "SELECT workspace_id,item_id,problem_id,state,held,owes,took_back,unsure,reason,delivered_at FROM feedback_delivery"),
            Map.entry(
                    "actions",
                    "SELECT id,workspace_id,kind,operation,state,attempts,stop_reason,write_started_at,ended_at FROM agent_action"),
            Map.entry(
                    "intents",
                    "SELECT workspace_id,item_id,intent_key,by_session,kind,state,reason,settled_at FROM send_intent"),
            Map.entry(
                    "news",
                    "SELECT workspace_id,item_id,n,news_id,delivery_id,delivery->>'effect' AS effect,decided_at FROM item_news"),
            Map.entry(
                    "reviews",
                    "SELECT r.id,r.workspace_id,r.status,t.run_id,t.reason,t.closed_at FROM review r LEFT JOIN review_target t ON t.workspace_id=r.workspace_id AND t.review_id=r.id"),
            Map.entry(
                    "occasions",
                    "SELECT workspace_id,item_id,event_id,name,state,reason,decided_at,last_attempted_at,retry_at FROM review_occasion"),
            Map.entry(
                    "unanswered",
                    "SELECT c.workspace_id,c.review_id,c.item_id,c.complete,c.not_selected,n.part_type,n.reason FROM reviews.review_coverage c LEFT JOIN reviews.review_not_checked n ON n.workspace_id=c.workspace_id AND n.review_id=c.review_id AND n.criterion_id=c.criterion_id AND n.item_id=c.item_id"));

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
                        // A question without an answer comes from a source that was not read to its end.
                        for (var path : List.of("receipt/scope", "receipt/status", "result/reason", "result/gap")) {
                            var field = envelope.at("/value/" + path);
                            if (field.isString()) call.set(path, field);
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
