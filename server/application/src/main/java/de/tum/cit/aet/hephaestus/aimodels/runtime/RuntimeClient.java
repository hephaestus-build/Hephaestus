package de.tum.cit.aet.hephaestus.aimodels.runtime;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
public class RuntimeClient {
    private final RestClient client;

    public RuntimeClient(
            RestClient.Builder builder,
            @Value("${hephaestus.runtime.url}") String url,
            @Value("${hephaestus.runtime.token}") String token) {
        if (token.isBlank() || token.length() < 32) throw new IllegalStateException("Missing runtime credential");
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build());
        factory.setReadTimeout(Duration.ofSeconds(30));
        client = builder.baseUrl(url)
                .requestFactory(factory)
                .defaultHeaders(headers -> headers.setBearerAuth(token))
                .build();
    }

    public JsonNode start(
            long workspace, String owner, String principal, long generation, String audience, JsonNode body) {
        return post(
                "start",
                workspace,
                owner,
                principal,
                generation,
                audience,
                body.required("run").asString(),
                body);
    }

    public JsonNode result(long workspace, long person, String audience, String key, JsonNode body) {
        return post("event", workspace, "mentor:" + person, "account:" + person, 1, audience, key, body);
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
        return post(
                "control",
                workspace,
                "run:" + run,
                principal,
                generation,
                audience,
                run + "/" + op + "/" + generation,
                body);
    }

    public JsonNode compile(long workspace, long account, String workflow, String source) {
        var body =
                JsonNodeFactory.instance.objectNode().put("workflow", workflow).put("source", source);
        var reply =
                post("compile", workspace, "workflow:" + workflow, "account:" + account, 1, "PERSONAL", workflow, body);
        if (!reply.path("ok").isBoolean() || !reply.path("ok").asBoolean()) {
            throw new IllegalArgumentException("Invalid workflow");
        }
        return reply.required("value");
    }

    public JsonNode post(
            String op,
            long workspace,
            String owner,
            String principal,
            long generation,
            String audience,
            String key,
            JsonNode body) {
        return Objects.requireNonNull(client.post()
                .uri("/internal/runtime/{op}", op)
                .contentType(MediaType.APPLICATION_JSON)
                .header("X-Runtime-Workspace", Long.toString(workspace))
                .header("X-Runtime-Owner", owner)
                .header("X-Runtime-Principal", principal)
                .header("X-Runtime-Generation", Long.toString(generation))
                .header("X-Runtime-Audience", audience)
                .body(Map.of("op", op, "workspace", Long.toString(workspace), "key", key, "body", body))
                .retrieve()
                .body(JsonNode.class));
    }
}
