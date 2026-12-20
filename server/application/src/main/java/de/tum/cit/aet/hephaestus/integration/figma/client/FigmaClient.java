package de.tum.cit.aet.hephaestus.integration.figma.client;

import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.PinnedOAuthApp;
import de.tum.cit.aet.hephaestus.core.WebClientConnectors;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ProviderReply;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.springframework.core.env.Environment;
import org.springframework.core.io.buffer.DataBufferLimitException;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
@ConditionalOnServerRole
public class FigmaClient implements PinnedOAuthApp {
    private final Environment environment;

    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    private final String base;
    private final WebClient client;
    private final Clock clock;

    public FigmaClient(WebClient.Builder builder, Clock clock, FigmaProperties properties, Environment environment) {
        this.environment = environment;
        this.base = properties.origin(environment);
        this.client = builder.baseUrl(base)
                .clientConnector(WebClientConnectors.systemDns())
                .codecs(codecs -> codecs.defaultCodecs().maxInMemorySize(16 * 1024 * 1024))
                .build();
        this.clock = clock;
    }

    @Override
    public String registrationId() {
        return "figma";
    }

    @Override
    public Registration registration(@Nullable String consentOrigin) {
        String origin = consentOrigin == null
                ? ""
                : FigmaProperties.origin(consentOrigin, environment, "hephaestus.auth.login-providers.figma.base-url");
        return new Registration(
                registrationId(),
                origin,
                "current_user:read file_content:read file_versions:read",
                origin + "/oauth",
                base + "/v1/oauth/token",
                base + "/v1/me");
    }

    @Override
    public Optional<Profile> profile(String accessToken) {
        if (!(me(accessToken) instanceof FigmaReply.Ok<Me> ok)) return Optional.empty();
        String handle = ok.value().handle();
        return Optional.of(new Profile(ok.value().id(), handle == null || handle.isBlank() ? "Figma account" : handle));
    }

    public record Me(String id, @Nullable String handle) {}

    public record Meta(
            @Nullable String version,
            Instant lastTouchedAt,
            String editorType,
            @Nullable String role,
            @Nullable String linkAccess) {}

    public record Version(
            String id, Instant createdAt, @Nullable String label, String userId) {}

    public record Versions(
            List<Version> versions,
            @Nullable String prevPage,
            @Nullable String nextPage) {}

    /** Raw dependencies can include other teams' work. Filter before storage, logging or use as evidence. */
    public record Node(JsonNode document, JsonNode components, JsonNode styles, Set<String> componentSetIds) {
        @Override
        public String toString() {
            return "Node[redacted]";
        }
    }

    public record Nodes(Map<String, Node> nodes) {}

    public FigmaReply<Me> me(String token) {
        return get(token, client.get().uri("/v1/me"), body -> {
            String id = text(body, "id");
            if (id.isBlank() || id.length() > 255) throw new IllegalArgumentException();
            return new FigmaReply.Ok<>(new Me(id, optional(body, "handle")));
        });
    }

    public FigmaReply<Meta> meta(String token, String key) {
        return get(token, client.get().uri("/v1/files/{key}/meta", key), body -> {
            var file = body.path("file");
            return new FigmaReply.Ok<>(new Meta(
                    optional(file, "version"),
                    Instant.parse(text(file, "last_touched_at")),
                    text(file, "editorType"),
                    optional(file, "role"),
                    optional(file, "link_access")));
        });
    }

    public FigmaReply<Versions> versions(String token, String key, @Nullable String page) {
        var request = client.get().uri("/v1/files/{key}/versions", builder -> {
            URI file = builder.build(key);
            // The provider already escaped its cursor. URI templates would escape each percent sign again.
            return page == null ? file : URI.create(file + "?" + page);
        });
        return get(token, request, body -> {
            var items = body.path("versions");
            var pagination = body.path("pagination");
            if (!items.isArray() || !pagination.isObject()) throw new IllegalArgumentException();
            var versions = new ArrayList<Version>();
            for (var item : items) {
                versions.add(new Version(
                        text(item, "id"),
                        Instant.parse(text(item, "created_at")),
                        optional(item, "label"),
                        text(item.path("user"), "id")));
            }
            return new FigmaReply.Ok<>(new Versions(
                    List.copyOf(versions),
                    pageQuery(key, pagination, "prev_page"),
                    pageQuery(key, pagination, "next_page")));
        });
    }

    // Only the query travels between calls. A page URL must never choose where the next bearer goes.
    private @Nullable String pageQuery(String key, JsonNode pagination, String field) {
        String link = optional(pagination, field);
        if (link == null) return null;
        URI uri = URI.create(link);
        String query = uri.getRawQuery();
        if (!link.startsWith(base + "/v1/files/" + key + "/versions?")
                || uri.getRawFragment() != null
                || query == null
                || query.isBlank()) throw new IllegalArgumentException();
        return query;
    }

    public FigmaReply<Nodes> nodes(String token, String key, List<String> ids, String version) {
        if (ids.isEmpty()) return new FigmaReply.Ok<>(new Nodes(Map.of()));
        var request = client.get()
                .uri("/v1/files/{key}/nodes?ids={ids}&version={version}", key, String.join(",", ids), version);
        return get(token, request, body -> {
            if (!version.equals(text(body, "version")) || !body.path("nodes").isObject())
                throw new IllegalArgumentException();
            var nodes = new HashMap<String, Node>();
            for (String id : ids) {
                var node = body.path("nodes").path(id);
                if (node.isNull()) return new FigmaReply.NodeMissing<>(id);
                var document = node.path("document");
                if (!id.equals(text(document, "id")) || !document.path("type").isString())
                    throw new IllegalArgumentException();
                var componentSetIds = node.has("componentSets")
                        ? Set.copyOf(metadata(node, "componentSets").propertyNames())
                        : Set.<String>of();
                nodes.put(
                        id,
                        new Node(document, metadata(node, "components"), metadata(node, "styles"), componentSetIds));
            }
            return new FigmaReply.Ok<>(new Nodes(Map.copyOf(nodes)));
        });
    }

    private static JsonNode metadata(JsonNode node, String field) {
        var map = node.path(field);
        if (!map.isObject()) throw new IllegalArgumentException();
        for (var value : map) {
            if (!value.isObject()) throw new IllegalArgumentException();
        }
        return map;
    }

    private static String text(JsonNode node, String field) {
        var value = node.path(field);
        if (!value.isString()) throw new IllegalArgumentException();
        return value.asString();
    }

    private static @Nullable String optional(JsonNode node, String field) {
        return node.hasNonNull(field) ? text(node, field) : null;
    }

    private <T> FigmaReply<T> get(
            String token, WebClient.RequestHeadersSpec<?> request, Function<JsonNode, FigmaReply<T>> parse) {
        FigmaReply<T> malformed = new FigmaReply.Unexpected<>(200);
        return request.headers(headers -> headers.setBearerAuth(token))
                .<FigmaReply<T>>exchangeToMono(response -> {
                    int status = response.statusCode().value();
                    if (status != 200)
                        return Mono.just(failure(status, response.headers().asHttpHeaders()));
                    return response.bodyToMono(byte[].class)
                            .map(bytes -> {
                                try {
                                    return parse.apply(JSON.readTree(bytes));
                                } catch (JacksonException | IllegalArgumentException | DateTimeParseException invalid) {
                                    return malformed;
                                }
                            })
                            .defaultIfEmpty(malformed)
                            .onErrorReturn(DataBufferLimitException.class, malformed);
                })
                .timeout(WebClientConnectors.CONNECT_TIMEOUT.plus(WebClientConnectors.READ_TIMEOUT))
                .onErrorReturn(new FigmaReply.Retryable<>())
                .blockOptional()
                .orElse(malformed);
    }

    private <T> FigmaReply<T> failure(int status, HttpHeaders headers) {
        return switch (status) {
            case 401 -> new FigmaReply.Unauthorized<>();
            case 403 -> new FigmaReply.AccessLost<>();
            case 404 -> new FigmaReply.FileGone<>();
            case 429 -> {
                var signal = new ProviderReply.Signal(status, ProviderReply.headersOf(headers), List.of(), null, null);
                var limit = (ProviderReply.Throttled) ProviderReply.classify(signal, clock.instant());
                yield new FigmaReply.Throttle<>(
                        limit, headers.getFirst("X-Figma-Rate-Limit-Type"), headers.getFirst("X-Figma-Plan-Tier"));
            }
            default -> status / 100 == 5 ? new FigmaReply.Retryable<>() : new FigmaReply.Unexpected<>(status);
        };
    }
}
