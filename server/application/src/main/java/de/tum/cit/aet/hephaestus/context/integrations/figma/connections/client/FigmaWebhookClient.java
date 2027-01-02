package de.tum.cit.aet.hephaestus.context.integrations.figma.connections.client;

import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.OAuthToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSetup.NewWebhook;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi.Failure;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi.Reason;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaCatalog;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.http.WebClientConnectors;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
@ConditionalOnServerRole
public final class FigmaWebhookClient {
    private final WebClient api;
    private final JsonMapper json;

    FigmaWebhookClient(WebClient.Builder builder, JsonMapper json) {
        this.json = json;
        api = builder.clone()
                .baseUrl("https://api.figma.com/v2")
                .clientConnector(WebClientConnectors.systemDns())
                .codecs(c -> c.defaultCodecs().maxInMemorySize(1024 * 1024))
                .build();
    }

    public record Context(String type, String id, String event) {
        public static Context of(String subscription) {
            var fields = subscription.split("/", 3);
            String scope = FigmaCatalog.scope(fields[1]);
            return new Context(scope.startsWith("file:") ? "file" : "project", scope.split(":", 2)[1], fields[2]);
        }

        public boolean matches(JsonNode webhook) {
            return type.equalsIgnoreCase(webhook.path("context").asString(""))
                    && id.equals(webhook.path("context_id").asString(""))
                    && event.equals(webhook.path("event_type").asString(""));
        }
    }

    public static String id(JsonNode hook) {
        var id = hook.path("id").asString("");
        if (!id.matches("[0-9]{1,30}")) throw new Failure(Reason.UNAVAILABLE);
        return id;
    }

    public JsonNode create(OAuthToken token, NewWebhook webhook) {
        var context = Context.of(Objects.requireNonNull(webhook.subscription()));
        return send(
                token,
                api.post()
                        .uri("/webhooks")
                        .bodyValue(Map.of(
                                "event_type",
                                context.event(),
                                "context",
                                context.type(),
                                "context_id",
                                context.id(),
                                "endpoint",
                                webhook.url(),
                                "passcode",
                                webhook.secret())));
    }

    public JsonNode read(OAuthToken token, String id) {
        return send(token, api.get().uri("/webhooks/{id}", id));
    }

    public List<JsonNode> list(OAuthToken token, Context context) {
        var result =
                send(token, api.get().uri("/webhooks?context={context}&context_id={id}", context.type(), context.id()));
        if (!result.path("webhooks").isArray()) throw new Failure(Reason.UNAVAILABLE);
        var matches = new ArrayList<JsonNode>();
        for (var webhook : result.path("webhooks")) {
            if (context.matches(webhook)) matches.add(webhook);
        }
        return matches;
    }

    public void delete(OAuthToken token, String id) {
        send(token, api.delete().uri("/webhooks/{id}", id));
    }

    private JsonNode send(OAuthToken token, WebClient.RequestHeadersSpec<?> request) {
        try {
            return request.headers(headers -> headers.setBearerAuth(token.accessToken()))
                    .exchangeToMono(response -> {
                        if (response.statusCode().is2xxSuccessful())
                            return response.bodyToMono(JsonNode.class).defaultIfEmpty(json.createObjectNode());
                        return Mono.<JsonNode>error(new Failure(
                                switch (response.statusCode().value()) {
                                    case 400, 401, 403 -> Reason.REFUSED;
                                    case 404 -> Reason.MISSING;
                                    default -> Reason.UNAVAILABLE;
                                }));
                    })
                    .blockOptional(WebClientConnectors.CONNECT_TIMEOUT.plus(WebClientConnectors.READ_TIMEOUT))
                    .orElseThrow(() -> new Failure(Reason.UNAVAILABLE));
        } catch (Failure failed) {
            throw failed;
        } catch (RuntimeException _) {
            throw new Failure(Reason.UNAVAILABLE);
        }
    }
}
