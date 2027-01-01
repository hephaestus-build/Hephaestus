package de.tum.cit.aet.hephaestus.platform.runtime;

import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.boot.http.client.HttpRedirects;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
public class RuntimeClient {
    /** The scope of a text run. It takes the place of the workspace id. */
    public static final String INSTANCE = "instance";

    private final RestClient client;

    public RuntimeClient(
            RestClient.Builder builder,
            @Value("${hephaestus.runtime.url}") String url,
            @Value("${hephaestus.runtime.token}") String token,
            @Value("${hephaestus.evidence.bucket:}") String bucket) {
        if (bucket.isBlank())
            throw new IllegalStateException(
                    "Set hephaestus.evidence.bucket before you start a server that runs Reviews.");
        if (token.isBlank() || token.length() < 32) throw new IllegalStateException("Missing runtime credential");
        client = builder.baseUrl(url)
                .requestFactory(ClientHttpRequestFactoryBuilder.jdk()
                        .build(HttpClientSettings.defaults()
                                .withTimeouts(Duration.ofSeconds(5), Duration.ofSeconds(30))
                                .withRedirects(HttpRedirects.DONT_FOLLOW)))
                .defaultHeaders(headers -> headers.setBearerAuth(token))
                .build();
    }

    public JsonNode start(
            long workspace, String owner, String principal, long generation, String audience, JsonNode body) {
        return send(
                "start",
                Long.toString(workspace),
                owner,
                principal,
                generation,
                audience,
                body.required("run").asString(),
                body);
    }

    public JsonNode control(
            long workspace, UUID run, String principal, long generation, String audience, boolean erase) {
        return control(workspace, run, principal, generation, audience, erase ? "erase" : "stop");
    }

    public JsonNode status(long workspace, UUID run, String principal, long generation, String audience) {
        return control(workspace, run, principal, generation, audience, "status");
    }

    private JsonNode control(long workspace, UUID run, String principal, long generation, String audience, String op) {
        var body = JsonNodeFactory.instance.objectNode().put("op", op).put("generation", generation);
        body.putObject("owner").put("kind", "run").put("id", run.toString());
        return send(
                "control",
                Long.toString(workspace),
                "run:" + run,
                principal,
                generation,
                audience,
                run + "/" + op + "/" + generation,
                body);
    }

    public JsonNode event(
            long workspace,
            String owner,
            String principal,
            long generation,
            String audience,
            String key,
            JsonNode body) {
        return send("event", Long.toString(workspace), owner, principal, generation, audience, key, body);
    }

    /**
     * @param source the method, or null for the standard method of the criteria
     * @param criteria what the workflow reads and asks, or null for a workflow that declares it in its source
     */
    public JsonNode compile(
            long workspace,
            long account,
            String workflow,
            @Nullable String source,
            @Nullable JsonNode criteria,
            JsonNode declarations) {
        var body = JsonNodeFactory.instance.objectNode().put("workflow", workflow);
        if (source != null) body.put("source", source);
        if (criteria != null) body.set("data", criteria);
        body.set("declarations", declarations);
        var reply = send(
                "compile",
                Long.toString(workspace),
                "workflow:" + workflow,
                "account:" + account,
                1,
                "PERSONAL",
                workflow,
                body);
        if (!reply.path("ok").isBoolean() || !reply.path("ok").asBoolean()) {
            var diagnostic = reply.path("diagnostic").asString("");
            if (diagnostic.length() <= 4096 && diagnostic.matches("workflow[.]ts:[1-9][0-9]{0,5}: [^\\p{Cntrl}]+"))
                throw new InvalidInputException(diagnostic);
            throw new InvalidInputException("Check the workflow source and try again.");
        }
        return reply.required("value");
    }

    /** A call to one session. A personal session belongs to one person, and every other session works for the workspace. */
    public JsonNode post(String op, long workspace, String owner, String principal, String key, JsonNode body) {
        String audience = owner.startsWith("session:personal:") ? "PERSONAL" : "OPERATIONAL";
        return send(op, Long.toString(workspace), owner, principal, 1, audience, key, body);
    }

    /** Starts one model call for the instance. Only this start and its erase use the scope of the instance. */
    public JsonNode startText(String run, String system, String prompt, Instant deadline) {
        var body = JsonNodeFactory.instance
                .objectNode()
                .put("mode", "text")
                .put("run", run)
                .put("system", system)
                .put("prompt", prompt)
                .put("deadline", deadline.toString());
        return send("start", INSTANCE, "run:" + run, "system", 1, "OPERATIONAL", run, body);
    }

    /** Ends the text run if it still runs, and removes its messages and its answer. */
    public JsonNode eraseText(String run) {
        var body = JsonNodeFactory.instance.objectNode().put("op", "erase").put("generation", 1);
        body.putObject("owner").put("kind", "run").put("id", run);
        return send("control", INSTANCE, "run:" + run, "system", 1, "OPERATIONAL", run + "/erase/1", body);
    }

    private JsonNode send(
            String op,
            String workspace,
            String owner,
            String principal,
            long generation,
            String audience,
            String key,
            JsonNode body) {
        return Objects.requireNonNull(client.post()
                .uri("/internal/runtime/{op}", op)
                .contentType(MediaType.APPLICATION_JSON)
                .header("X-Runtime-Workspace", workspace)
                .header("X-Runtime-Owner", owner)
                .header("X-Runtime-Principal", principal)
                .header("X-Runtime-Generation", Long.toString(generation))
                .header("X-Runtime-Audience", audience)
                .body(Map.of("op", op, "workspace", workspace, "key", key, "body", body))
                .retrieve()
                .body(JsonNode.class));
    }
}
