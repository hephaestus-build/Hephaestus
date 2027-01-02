package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionInput;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.OAuthToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.calls.ProviderLimits;
import de.tum.cit.aet.hephaestus.context.entities.items.conformance.ActionsContract;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.client.FigmaTransport;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.client.reactive.MockClientHttpRequest;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeStrategies;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Keeps comments and reactions as Figma does, and answers as its API does. */
@Tag("unit")
class FigmaActionsTest implements ActionsContract {
    private static final String COMMENTS = "/v1/files/abc123/comments";
    private final JsonMapper json = JsonMapper.builder().build();
    private final Map<String, ObjectNode> comments = new LinkedHashMap<>();
    private final FigmaTransport api = new FigmaTransport(
            WebClient.builder().exchangeFunction(request -> {
                var answer = answer(request);
                return Mono.just(ClientResponse.create(answer == null ? HttpStatus.NOT_FOUND : HttpStatus.OK)
                        .body(answer == null ? "{}" : answer)
                        .build());
            }),
            new ProviderLimits(Clock.systemUTC()),
            Clock.systemUTC(),
            json);

    /** @return null when Figma has no such comment or reaction */
    private @Nullable String answer(ClientRequest request) {
        String path = request.url().getPath();
        if (path.equals("/v1/me")) return "{\"id\":\"writer\"}";
        if (path.equals("/v1/files/abc123/nodes")) return FigmaCourseTest.NODE;
        if (!path.startsWith(COMMENTS)) throw new AssertionError(path);
        var names = path.substring(COMMENTS.length()).split("/", -1);
        boolean posts = request.method().equals(HttpMethod.POST);
        if (names.length == 1) return posts ? comment(body(request)) : list();
        if (names.length == 2) return comments.remove(names[1]) == null ? null : "{}";
        else {
            var message = Objects.requireNonNull(comments.get(names[1]));
            if (!posts && message.path("reactions").isEmpty()) return null;
            var reactions = message.putArray("reactions");
            if (posts) {
                var reaction = reactions.addObject();
                reaction.put("emoji", body(request).path("emoji").asString());
                reaction.putObject("user").put("id", "writer");
            }
        }
        return "{}";
    }

    private JsonNode body(ClientRequest request) {
        var http = new MockClientHttpRequest(request.method(), request.url());
        request.writeTo(http, ExchangeStrategies.withDefaults()).block();
        return json.readTree(http.getBodyAsString().blockOptional().orElseThrow());
    }

    private String list() {
        var answer = json.createObjectNode();
        var all = answer.putArray("comments");
        comments.values().forEach(all::add);
        return answer.toString();
    }

    private String comment(JsonNode sent) {
        String id = "10" + comments.size();
        var comment = json.createObjectNode()
                .put("file_key", "abc123")
                .put("id", id)
                .put("created_at", "2026-03-05T14:00:00Z")
                .put("message", sent.path("message").asString());
        comment.putObject("user").put("id", "writer").put("handle", "Reviewer");
        comment.putArray("reactions");
        if (sent.has("comment_id"))
            comment.put("parent_id", sent.path("comment_id").asString());
        if (sent.has("client_meta")) comment.set("client_meta", sent.path("client_meta"));
        comments.put(id, comment);
        return comment.toString();
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.FIGMA;
    }

    @Override
    public Ground ground() {
        var root = (ObjectNode) json.readTree(FigmaCourseTest.ROOT);
        root.putArray("reactions");
        comments.put("100", root);
        var receiver = new Receiver(1, 2);
        var transport = api.bind(
                receiver,
                3,
                FigmaApi.ORIGIN,
                "writer",
                new ConnectionVersion(1, 1),
                Optional.of(new OAuthToken(UUID.randomUUID(), "test", "renew", Instant.MAX)),
                ConnectionPurpose.WORK);
        return new Ground(
                new ConnectionClient(receiver, transport, FigmaApi.READS),
                FigmaActions.declarations((owner, item) -> Optional.of("abc123").filter(key -> item.equals("9"))),
                "41",
                new ActionInput.Address("9", Optional.empty()),
                "6:7",
                new ActionInput.Address("9", Optional.of("100")),
                new ActionHandler.Location("100", "6:7"),
                Optional.empty());
    }

    @Override
    public List<String> shown() {
        return comments.values().stream().map(ObjectNode::toString).toList();
    }
}
