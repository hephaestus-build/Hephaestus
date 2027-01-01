package de.tum.cit.aet.hephaestus.context.integrations.figma.connections.client;

import static de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi.Reason.MISSING;
import static de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi.Reason.REFUSED;
import static de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi.Reason.TOO_LARGE;
import static de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi.Reason.UNAVAILABLE;

import de.tum.cit.aet.hephaestus.context.connections.contract.RateLimitSnapshot;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Operation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderTransport;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Change;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Read;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Transport;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun;
import de.tum.cit.aet.hephaestus.context.connections.integrations.calls.ProviderLimits;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi.Comment;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi.Failure;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi.Message;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi.Node;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi.Reaction;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaCatalog;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaLimits;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.http.WebClientConnectors;
import java.net.URI;
import java.time.Clock;
import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.core.io.buffer.DataBufferLimitException;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient.RequestHeadersSpec;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
@ConditionalOnServerRole
public class FigmaTransport implements ProviderTransport, FigmaLimits {
    private static final byte[] PNG = {(byte) 137, 80, 78, 71, 13, 10, 26, 10};
    private final WebClient api;
    private final WebClient images;
    private final ProviderLimits limits;
    private final Clock clock;
    private final JsonMapper json;

    public FigmaTransport(WebClient.Builder builder, ProviderLimits limits, Clock clock, JsonMapper json) {
        this.limits = limits;
        this.clock = clock;
        this.json = json;
        var bounded = builder.clone().codecs(c -> c.defaultCodecs().maxInMemorySize(16 * 1024 * 1024));
        api = bounded.clone()
                .clientConnector(WebClientConnectors.systemDns())
                .baseUrl("https://api.figma.com")
                .build();
        images = bounded.clientConnector(WebClientConnectors.ssrfGuarded())
                .codecs(c -> c.defaultCodecs().maxInMemorySize(ItemParts.MAX_IMAGE_BYTES))
                .build();
    }

    @Override
    public String provider() {
        return "figma";
    }

    @Override
    public Optional<RateLimitSnapshot> limitOf(String account) {
        return limits.latest(limit(account)::equals);
    }

    private static String limit(String account) {
        return "figma:" + account;
    }

    @Override
    public Transport bind(
            Receiver receiver,
            long server,
            URI origin,
            String team,
            ConnectionVersion version,
            Set<Operation> allowed,
            Optional<CredentialBundle> credential) {
        if (!FigmaApi.ORIGIN.equals(origin)
                || team.isBlank()
                || !(credential.orElseThrow() instanceof CredentialBundle.OAuthToken bearer)
                || bearer.token().isBlank()
                || !clock.instant().isBefore(bearer.expiresAt())) throw Failure.credential();
        var client = api.mutate()
                .defaultHeaders(headers -> headers.setBearerAuth(bearer.token()))
                .build();
        String limit = limit(team);
        var subject = account(client, limit).path("id");
        if (!subject.isString() || !team.equals(subject.asString())) throw Failure.credential();
        var owner = new Principal(receiver.workspaceId(), receiver.connectionId(), server, provider(), team, team);
        return new Transport() {
            @Override
            public Principal principal() {
                return owner;
            }

            @Override
            @SuppressWarnings("unchecked") // Each result type is fixed by the identity of the registered request.
            public <Q, R> R read(Read<Q, R> operation, Q request) {
                if ((operation == FigmaApi.PAGES || operation == FigmaApi.CONTENT)
                        && request instanceof FigmaApi.Revision revision)
                    return (R) readJson(
                            client.get()
                                    .uri(
                                            operation == FigmaApi.PAGES
                                                    ? "/v1/files/{key}?depth=2&version={version}"
                                                    : "/v1/files/{key}?version={version}",
                                            revision.file(),
                                            revision.version()),
                            limit);
                if (operation == FigmaApi.IMAGE && request instanceof Node node) return (R) image(client, limit, node);
                if (operation == FigmaApi.NODE && request instanceof Node node)
                    return (R) readJson(
                            client.get()
                                    .uri(
                                            "/v1/files/{key}/nodes?ids={id}&version={version}",
                                            node.file(),
                                            node.id(),
                                            node.version()),
                            limit);
                if (operation == FigmaApi.LIST
                        && request instanceof SyncRun.FullPageRequest page
                        && page.cursor().isEmpty())
                    return (R) FigmaCatalog.page(
                            page.key().list(), key -> read(FigmaApi.META, key), key -> read(FigmaApi.FILES, key));
                if (operation == FigmaApi.RECHECK && request instanceof String id)
                    return (R)
                            FigmaCatalog.recheck(id, key -> read(FigmaApi.META, key), key -> read(FigmaApi.FILES, key));
                if (operation == FigmaApi.VERSIONS && request instanceof FigmaApi.Versions versions)
                    return (R) readJson(
                            client.get()
                                    .uri(uri -> uri.path("/v1/files/{key}/versions")
                                            .queryParamIfPresent("before", versions.before())
                                            .build(versions.file())),
                            limit);
                if (!(request instanceof String key)) throw new IllegalArgumentException();
                String path;
                if (operation == FigmaApi.FILE) path = "/v1/files/{key}?depth=2";
                else if (operation == FigmaApi.META) path = "/v1/files/{key}/meta";
                else if (operation == FigmaApi.FILES) path = "/v2/folders/{key}/files";
                else if (operation == FigmaApi.COMMENTS) path = "/v1/files/{key}/comments";
                else throw new IllegalArgumentException();
                return (R) readJson(client.get().uri(path, FigmaApi.key(key)), limit);
            }

            @Override
            @SuppressWarnings("unchecked") // As for read. Match by identity before making any change.
            public <Q, R> R change(Change<Q, R> operation, Q request) {
                if (request instanceof Comment comment
                        && ((operation == FigmaApi.COMMENT && comment.frame().isPresent())
                                || (operation == FigmaApi.REPLY
                                        && comment.parent().isPresent()))) {
                    var body = json.createObjectNode().put("message", comment.message());
                    comment.parent().ifPresent(id -> body.put("comment_id", id));
                    comment.frame()
                            .ifPresent(id -> body.putObject("client_meta")
                                    .put("node_id", id)
                                    .putObject("node_offset")
                                    .put("x", 0)
                                    .put("y", 0));
                    return (R) object(send(
                            client.post()
                                    .uri("/v1/files/{key}/comments", comment.file())
                                    .bodyValue(body),
                            limit,
                            () -> comment.permit().admit(operation)));
                }
                if (operation == FigmaApi.DELETE && request instanceof Message message) {
                    send(
                            client.delete().uri("/v1/files/{key}/comments/{id}", message.file(), message.comment()),
                            limit,
                            () -> message.permit().admit(operation));
                } else if (request instanceof Reaction reaction && operation == FigmaApi.REACT) {
                    send(
                            client.post()
                                    .uri(
                                            "/v1/files/{key}/comments/{id}/reactions",
                                            reaction.message().file(),
                                            reaction.message().comment())
                                    .bodyValue(Map.of("emoji", reaction.emoji())),
                            limit,
                            () -> reaction.message().permit().admit(operation));
                } else if (request instanceof Reaction reaction && operation == FigmaApi.UNREACT) {
                    send(
                            client.delete()
                                    .uri(
                                            "/v1/files/{key}/comments/{id}/reactions?emoji={emoji}",
                                            reaction.message().file(),
                                            reaction.message().comment(),
                                            reaction.emoji()),
                            limit,
                            () -> reaction.message().permit().admit(operation));
                } else throw new IllegalArgumentException();
                return (R) Boolean.TRUE;
            }
        };
    }

    /** This address belongs to the token alone, so each refusal here is one of the token. */
    private JsonNode account(WebClient client, String limit) {
        try {
            return readJson(client.get().uri("/v1/me"), limit);
        } catch (Failure failed) {
            throw failed.reason() == REFUSED ? Failure.credential(failed) : failed;
        }
    }

    private byte[] image(WebClient client, String limit, Node node) {
        for (int attempt = 0; attempt < 2; attempt++) {
            var rendered = readJson(
                            client.get()
                                    .uri(
                                            "/v1/images/{key}?ids={id}&version={version}&format=png",
                                            node.file(),
                                            node.id(),
                                            node.version()),
                            limit)
                    .path("images")
                    .path(node.id());
            if (!rendered.isString()) throw new Failure(MISSING);
            URI uri;
            try {
                uri = URI.create(rendered.asString());
            } catch (IllegalArgumentException _) {
                throw new Failure(UNAVAILABLE);
            }
            if (!"https".equals(uri.getScheme())
                    || uri.getHost() == null
                    || !(uri.getHost().endsWith(".figma.com")
                            || uri.getHost().equals("figma-alpha-api.s3.us-west-2.amazonaws.com")
                            || uri.getHost().equals("figma-alpha-api.s3.amazonaws.com"))
                    || uri.getRawUserInfo() != null
                    || uri.getPort() != -1
                    || uri.getFragment() != null) throw new Failure(REFUSED);
            try {
                byte[] bytes = send(images.get().uri(uri), limit);
                if (bytes.length <= PNG.length || !Arrays.equals(bytes, 0, PNG.length, PNG, 0, PNG.length))
                    throw new Failure(UNAVAILABLE);
                if (bytes.length > ItemParts.MAX_IMAGE_BYTES) throw new Failure(TOO_LARGE);
                return bytes;
            } catch (Failure expired) {
                if (expired.reason() != REFUSED && expired.reason() != MISSING) throw expired;
            }
        }
        throw new Failure(UNAVAILABLE);
    }

    private JsonNode readJson(RequestHeadersSpec<?> request, String limit) {
        return object(send(request, limit));
    }

    private JsonNode object(byte[] bytes) {
        try {
            var value = json.readTree(bytes);
            if (!value.isObject()) throw new Failure(UNAVAILABLE);
            return value;
        } catch (JacksonException _) {
            throw new Failure(UNAVAILABLE);
        }
    }

    private byte[] send(RequestHeadersSpec<?> request, String limit) {
        return send(request, limit, () -> {});
    }

    private byte[] send(RequestHeadersSpec<?> request, String limit, Runnable beforeSend) {
        limits.check(limit);
        beforeSend.run();
        var start = clock.instant();
        try {
            return request.exchangeToMono(response -> {
                        int status = response.statusCode().value();
                        if (status == 429) {
                            String retry = response.headers().asHttpHeaders().getFirst(HttpHeaders.RETRY_AFTER);
                            var now = clock.instant();
                            var until = retry != null && retry.matches("[0-9]{1,9}")
                                    ? now.plusSeconds(Math.min(86400, Math.max(1, Long.parseLong(retry))))
                                    : limits.refusedWithoutTime(limit, start);
                            limits.observed(limit, RateLimitSnapshot.observed(null, null, null, now, until, now));
                            return Mono.<byte[]>error(new ProviderReply.ThrottleException(until));
                        }
                        if (!response.statusCode().is2xxSuccessful())
                            return Mono.<byte[]>error(
                                    switch (status) {
                                        case 401 -> Failure.credential();
                                        case 403 -> new Failure(REFUSED);
                                        case 404, 410 -> new Failure(MISSING);
                                        case 413 -> new Failure(TOO_LARGE);
                                        default -> new Failure(UNAVAILABLE);
                                    });
                        limits.accepted(limit, start);
                        return response.bodyToMono(byte[].class).defaultIfEmpty(new byte[0]);
                    })
                    .blockOptional(WebClientConnectors.CONNECT_TIMEOUT.plus(WebClientConnectors.READ_TIMEOUT))
                    .orElseThrow(() -> new Failure(UNAVAILABLE));
        } catch (ProviderReply.ThrottleException | Failure failure) {
            throw failure;
        } catch (DataBufferLimitException _) {
            throw new Failure(TOO_LARGE);
        } catch (RuntimeException _) {
            // HTTP exceptions can include the signed image address.
            throw new Failure(UNAVAILABLE);
        }
    }
}
