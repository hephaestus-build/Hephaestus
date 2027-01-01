package de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.ImageRead;
import de.tum.cit.aet.hephaestus.context.connections.integrations.calls.ProviderReads;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.model.OutlineApiKey;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.model.OutlineAuth;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.model.OutlineCollectionModel;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.model.OutlineComment;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.model.OutlineDocumentModel;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.model.OutlineNavigationNode;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.model.OutlineTeam;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.model.OutlineUser;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.model.OutlineWebhookSubscription;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineApiException;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineApiException.Reason;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Deletion;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Person;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineWebhookEvents;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.credential.OutlineApiKeyClient;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.webhooks.ingress.OutlineWebhookClient;
import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.core.io.buffer.DataBufferLimitException;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.BodyExtractors;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;

@Component
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true", matchIfMissing = false)
public class OutlineApiClient implements OutlineApiKeyClient, OutlineWebhookClient {

    public interface PageReader {
        <T extends @Nullable Object> T read(Supplier<T> page);
    }

    private static final Logger log = LoggerFactory.getLogger(OutlineApiClient.class);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);

    /** Three attempts that all time out, and the waits between them. */
    private static final Duration LONGEST_READ = Duration.ofSeconds(35);

    static final int PAGE_LIMIT = 100;

    static final int MAX_PAGES = 1000;

    // Envelope shapes, one per call. Explicit ParameterizedTypeReferences because the {data,pagination}
    // wrapper is generic — the generated models describe only the inner data payload.
    static final ParameterizedTypeReference<OutlineResponse<OutlineAuth>> AUTH_INFO =
            new ParameterizedTypeReference<>() {};
    private static final ParameterizedTypeReference<OutlineResponse<List<OutlineApiKey>>> API_KEY_LIST =
            new ParameterizedTypeReference<>() {};
    private static final ParameterizedTypeReference<OutlineResponse<List<OutlineCollectionModel>>> COLLECTION_LIST =
            new ParameterizedTypeReference<>() {};
    private static final ParameterizedTypeReference<OutlineResponse<OutlineCollectionModel>> COLLECTION_INFO =
            new ParameterizedTypeReference<>() {};
    private static final ParameterizedTypeReference<OutlineResponse<List<OutlineNavigationNode>>> COLLECTION_DOCUMENTS =
            new ParameterizedTypeReference<>() {};
    private static final ParameterizedTypeReference<OutlineResponse<List<OutlineDocumentModel>>> DOCUMENT_LIST =
            new ParameterizedTypeReference<>() {};
    private static final ParameterizedTypeReference<OutlineResponse<OutlineDocumentModel>> DOCUMENT_INFO =
            new ParameterizedTypeReference<>() {};
    private static final ParameterizedTypeReference<OutlineResponse<String>> EXPORT =
            new ParameterizedTypeReference<>() {};
    private static final ParameterizedTypeReference<OutlineResponse<List<OutlineWebhookSubscription>>>
            WEBHOOK_SUBSCRIPTION_LIST = new ParameterizedTypeReference<>() {};
    private static final ParameterizedTypeReference<OutlineResponse<OutlineWebhookSubscription>> WEBHOOK_SUBSCRIPTION =
            new ParameterizedTypeReference<>() {};

    private static final ParameterizedTypeReference<OutlineResponse<OutlineComment>> COMMENT_INFO =
            new ParameterizedTypeReference<>() {};
    private static final ParameterizedTypeReference<Map<String, Object>> WRITTEN =
            new ParameterizedTypeReference<>() {};

    private final WebClient webClient;
    private final ProviderReads reads;
    private final OutlineLimits limits;
    private final OutlineOriginPolicy originPolicy;

    @Autowired
    public OutlineApiClient(
            ProviderReads reads,
            OutlineLimits limits,
            @Qualifier("outlineWebClient") WebClient webClient,
            OutlineOriginPolicy originPolicy) {
        this.webClient = webClient;
        this.reads = reads;
        this.limits = limits;
        this.originPolicy = originPolicy;
    }

    /** Identity from Outline's {@code auth.info}. The team id is stable per instance and becomes the account of the connection. */
    public record OutlineIdentity(
            String teamId,
            @Nullable String teamName,
            @Nullable String userId) {
        public Optional<String> activeOwner() {
            return Optional.ofNullable(userId).filter(id -> !id.isBlank() && id.length() <= 64);
        }
    }

    /**
     * Validates a token via {@code auth.info}, returning the resolved identity. Throws
     * {@link OutlineApiException} on an unreachable host, a rejected token, or a response without a team.
     */
    @Override
    public OutlineIdentity validateToken(String serverUrl, String token) {
        String resolvedUrl = resolveAndValidateServerUrl(serverUrl);
        OutlineResponse<OutlineAuth> response = post(resolvedUrl, token, "/api/auth.info", Map.of(), AUTH_INFO);
        if (response == null
                || response.data() == null
                || response.data().getTeam() == null
                || response.data().getTeam().getId() == null) {
            throw new OutlineApiException(
                    "Outline auth.info returned no team for this API key", Reason.NO_TEAM_IN_THE_ANSWER);
        }
        OutlineTeam team = response.data().getTeam();
        OutlineUser user = response.data().getUser();
        String owner = user != null && user.getDeletedAt() == null && Boolean.FALSE.equals(user.getIsSuspended())
                ? user.getId()
                : null;
        return new OutlineIdentity(Objects.requireNonNull(team.getId()), team.getName(), owner);
    }

    public record OutlineTokenDescription(
            @Nullable String name,
            @Nullable String last4,
            @Nullable Instant expiresAt,
            @Nullable Instant lastActiveAt) {}

    /**
     * Describes the token via {@code apiKeys.list}, matched on the {@code last4} suffix. Empty when the key
     * is absent or {@code apiKeys.list} is out of scope — such a token still works for content sync, so
     * missing metadata must not surface as an error.
     */
    @Override
    public Optional<OutlineTokenDescription> describeToken(String serverUrl, String token) {
        String resolvedUrl = resolveAndValidateServerUrl(serverUrl);
        OutlineResponse<List<OutlineApiKey>> response;
        try {
            response = post(resolvedUrl, token, "/api/apiKeys.list", Map.of("limit", PAGE_LIMIT), API_KEY_LIST);
        } catch (OutlineApiException e) {
            if (OutlineRefusals.isForbidden(e)) {
                log.debug("Outline apiKeys.list is not in this token's scope — token metadata unavailable");
                return Optional.empty();
            }
            throw e;
        }
        if (response == null || response.data() == null || token.length() < 4) {
            return Optional.empty();
        }
        String suffix = token.substring(token.length() - 4);
        return response.data().stream()
                .filter(key -> suffix.equals(key.getLast4()))
                .findFirst()
                .map(key -> new OutlineTokenDescription(
                        key.getName(), key.getLast4(), key.getExpiresAt(), key.getLastActiveAt()));
    }

    public List<OutlineCollectionModel> listCollections(String serverUrl, String token, PageReader pages) {
        String url = resolveAndValidateServerUrl(serverUrl);
        return listCollections(
                false,
                request -> pages.read(() -> post(url, token, "/api/collections.list", request, COLLECTION_LIST)));
    }

    /** A person gets one short attempt per page. Only the picker can use part of the list. */
    public List<OutlineCollectionModel> listCollections(String serverUrl, String token, Person person) {
        String url = resolveAndValidateServerUrl(serverUrl);
        boolean picker = person == Person.PICKER;
        Instant deadline = limits.now().plusSeconds(15);
        return listCollections(picker, request -> {
            Duration left = picker ? Duration.ofSeconds(3) : Duration.between(limits.now(), deadline);
            if (!left.isPositive()) throw new OutlineApiException("The Outline collection listing timed out");
            return once(url, token, "/api/collections.list", request, COLLECTION_LIST, left);
        });
    }

    private List<OutlineCollectionModel> listCollections(
            boolean picker, Function<Map<String, Object>, OutlineResponse<List<OutlineCollectionModel>>> read) {
        Map<String, OutlineCollectionModel> all = new LinkedHashMap<>();
        for (int page = 0; page < (picker ? 5 : MAX_PAGES); page++) {
            var body = read.apply(Map.of("offset", page * PAGE_LIMIT, "limit", PAGE_LIMIT));
            var rows = OutlineResponse.requirePage(body, "collections.list");
            // An insertion before the offset can repeat a row. Keep its latest permission.
            for (var row : rows) {
                String id = row == null ? null : row.getId();
                if (id == null || id.isBlank())
                    throw new OutlineApiException("Outline returned a collection without an ID");
                all.put(id, row);
            }
            if (rows.size() < PAGE_LIMIT) return List.copyOf(all.values());
        }
        if (picker) return List.copyOf(all.values());
        throw new OutlineApiException("Outline collection listing exceeded its page limit");
    }

    /**
     * Fetches a collection's document tree ({@code collections.documents}); {@code children} carry the
     * nesting the sync flattens into parent relationships.
     */
    public List<OutlineNavigationNode> listCollectionDocuments(String serverUrl, String token, String collectionId) {
        String resolvedUrl = resolveAndValidateServerUrl(serverUrl);
        OutlineResponse<List<OutlineNavigationNode>> body = post(
                resolvedUrl, token, "/api/collections.documents", Map.of("id", collectionId), COLLECTION_DOCUMENTS);
        return OutlineResponse.requirePage(body, "collections.documents");
    }

    /**
     * Lists per-document metadata ({@code documents.list}, newest-{@code updatedAt} first). Ordering matters:
     * the sync spends its bounded export budget front-to-back, and {@code updatedAt} is the incremental cursor.
     */
    public List<OutlineDocumentModel> listDocuments(
            String serverUrl, String token, String collectionId, PageReader pages) {
        String resolvedUrl = resolveAndValidateServerUrl(serverUrl);
        List<OutlineDocumentModel> all = new ArrayList<>();
        for (int page = 0, offset = 0; page < MAX_PAGES; page++, offset += PAGE_LIMIT) {
            Map<String, Object> request = Map.of(
                    "collectionId",
                    collectionId,
                    "offset",
                    offset,
                    "limit",
                    PAGE_LIMIT,
                    "sort",
                    "updatedAt",
                    "direction",
                    "DESC");
            OutlineResponse<List<OutlineDocumentModel>> body =
                    pages.read(() -> post(resolvedUrl, token, "/api/documents.list", request, DOCUMENT_LIST));
            List<OutlineDocumentModel> pageData =
                    OutlineResponse.requirePage(body, "documents.list for collection " + collectionId);
            if (pageData.isEmpty()) {
                return all;
            }
            all.addAll(pageData);
            if (pageData.size() < PAGE_LIMIT) {
                return all;
            }
        }
        throw OutlineResponse.pageCapExhausted("documents.list", collectionId, all.size());
    }

    /** Empty only when Outline itself answers that it has no such comment. */
    Optional<OutlineComment> comment(String serverUrl, String token, UUID id) {
        try {
            var answer = post(
                    resolveAndValidateServerUrl(serverUrl),
                    token,
                    "/api/comments.info",
                    Map.of("id", id.toString(), "includeAnchorText", true),
                    COMMENT_INFO);
            if (answer == null
                    || answer.data() == null
                    || !id.toString().equals(answer.data().getId()))
                throw new OutlineApiException("Outline returned no comment");
            return Optional.of(answer.data());
        } catch (OutlineApiException e) {
            if (OutlineRefusals.isNotFound(e)) return Optional.empty();
            throw e;
        }
    }

    /** One attempt. A redirect or another answer than JSON is no confirmation. */
    void write(String serverUrl, String token, String path, Map<String, Object> body) {
        var answer = once(resolveAndValidateServerUrl(serverUrl), token, path, body, WRITTEN, REQUEST_TIMEOUT);
        if (answer == null || answer.isEmpty()) throw new OutlineApiException("Outline did not confirm " + path);
    }

    /**
     * Fetches one document's metadata ({@code documents.info}); empty when Outline does not have it (the
     * webhook refresh treats that as a tombstone), and every other failure is thrown.
     */
    public Optional<OutlineDocumentModel> getDocumentInfo(String serverUrl, String token, String documentId) {
        String resolvedUrl = resolveAndValidateServerUrl(serverUrl);
        OutlineResponse<OutlineDocumentModel> body;
        try {
            body = post(resolvedUrl, token, "/api/documents.info", Map.of("id", documentId), DOCUMENT_INFO);
        } catch (OutlineApiException e) {
            if (OutlineRefusals.isNotFound(e)) {
                return Optional.empty();
            }
            throw e;
        }
        OutlineDocumentModel document = body == null ? null : body.data();
        if (document == null) {
            throw new OutlineApiException("Outline documents.info returned no data for document " + documentId);
        }
        return Optional.of(document);
    }

    /** {@link #getDocumentInfo}, but also empty on a 403 that is about this document and not about the key. */
    public Optional<OutlineDocumentModel> findReadableDocument(String serverUrl, String token, String documentId) {
        try {
            return getDocumentInfo(serverUrl, token, documentId);
        } catch (OutlineApiException e) {
            if (OutlineRefusals.hides(e)) return Optional.empty();
            throw e;
        }
    }

    /**
     * Asks {@code collections.info} whether a collection is deleted.
     */
    public Deletion collectionDeleted(String serverUrl, String token, String collectionId) {
        String resolvedUrl = resolveAndValidateServerUrl(serverUrl);
        try {
            post(resolvedUrl, token, "/api/collections.info", Map.of("id", collectionId), COLLECTION_INFO);
            return Deletion.NO;
        } catch (OutlineApiException e) {
            if (OutlineRefusals.hides(e)) return Deletion.UNKNOWN;
            if (OutlineRefusals.isNotFound(e)) return Deletion.YES;
            throw e;
        }
    }

    /**
     * Lists a collection's ARCHIVED documents ({@code documents.list} with {@code statusFilter:["archived"]}).
     * Outline's default listing excludes archived documents, so without this call the tombstone-by-absence
     * sweep would wipe an archived (soft-deleted, recoverable) document as a permanent delete.
     *
     * <p>The order is by creation, which never changes. By change, a document could move to a page that was read
     * already: Outline also saves the archived children of a document that somebody archives.
     *
     * <p>Two documents can have the same time of creation, and Outline may give those in another order for each request.
     * So each page after the first starts with a document that is newer than the last one read, and all documents of
     * that last time come again. If a page does not start with a newer one, a document left the archive meanwhile and
     * one can be missing. The sweep would erase it, so the list fails. For a document that is not archived, the document
     * tree of the collection shows that it is still there.
     */
    public List<OutlineDocumentModel> listArchivedDocuments(
            String serverUrl, String token, String collectionId, PageReader pages) {
        String resolvedUrl = resolveAndValidateServerUrl(serverUrl);
        Map<String, OutlineDocumentModel> all = new LinkedHashMap<>();
        Instant lastRead = null;
        int start = 0;
        for (int page = 0; page < MAX_PAGES; page++) {
            Map<String, Object> request = Map.of(
                    "collectionId",
                    collectionId,
                    "offset",
                    start,
                    "limit",
                    PAGE_LIMIT,
                    "sort",
                    "createdAt",
                    "direction",
                    "DESC",
                    "statusFilter",
                    List.of("archived"));
            OutlineResponse<List<OutlineDocumentModel>> body =
                    pages.read(() -> post(resolvedUrl, token, "/api/documents.list", request, DOCUMENT_LIST));
            List<OutlineDocumentModel> pageData =
                    OutlineResponse.requirePage(body, "documents.list[archived] for collection " + collectionId);
            if (lastRead != null && (pageData.isEmpty() || !OutlineResponse.isNewer(pageData.getFirst(), lastRead))) {
                throw new OutlineApiException("The archived documents of collection "
                        + collectionId
                        + " changed while Hephaestus read them. The next sync reads them again.");
            }
            for (OutlineDocumentModel document : pageData) {
                if (document.getId() != null) all.putIfAbsent(document.getId(), document);
            }
            if (pageData.size() < PAGE_LIMIT) {
                return List.copyOf(all.values());
            }
            lastRead = pageData.getLast().getCreatedAt();
            int newer = OutlineResponse.lastNewer(pageData, lastRead);
            // The next request would be the same one.
            if (newer < 1) {
                throw new OutlineApiException("Collection "
                        + collectionId
                        + " has too many archived documents with the same time of creation to read each of them.");
            }
            start += newer;
        }
        throw OutlineResponse.pageCapExhausted("documents.list[archived]", collectionId, all.size());
    }

    /**
     * Lists the webhook subscriptions the token owns ({@code webhookSubscriptions.list}). The
     * registrar's self-heal pass diffs its stored subscription id against this.
     */
    @Override
    public List<Subscription> listWebhookSubscriptions(String serverUrl, String token) {
        String resolvedUrl = resolveAndValidateServerUrl(serverUrl);
        List<Subscription> all = new ArrayList<>();
        for (int page = 0, offset = 0; page < MAX_PAGES; page++, offset += PAGE_LIMIT) {
            OutlineResponse<List<OutlineWebhookSubscription>> body = post(
                    resolvedUrl,
                    token,
                    "/api/webhookSubscriptions.list",
                    Map.of("offset", offset, "limit", PAGE_LIMIT),
                    WEBHOOK_SUBSCRIPTION_LIST);
            var pageData = OutlineResponse.requirePage(body, "webhookSubscriptions.list");
            for (var row : pageData)
                all.add(new Subscription(
                        row.getId(),
                        row.getName(),
                        row.getUrl(),
                        Boolean.TRUE.equals(row.getEnabled())
                                && row.getEvents() != null
                                && row.getEvents().containsAll(OutlineWebhookEvents.SUBSCRIBED_EVENTS)));
            if (pageData.size() < PAGE_LIMIT) {
                return all;
            }
        }
        throw new OutlineApiException("Outline subscription listing exceeded its page limit");
    }

    ImageRead image(String serverUrl, String token, UUID id) {
        String origin = resolveAndValidateServerUrl(serverUrl);
        String path = "/api/attachments.redirect";
        requireSendable(origin, path);
        URI target;
        try {
            var redirect = executeCall(
                    origin,
                    path,
                    () -> webClient
                            .post()
                            .uri(origin + path)
                            .headers(headers -> headers.setBearerAuth(token))
                            .bodyValue(Map.of("id", id))
                            .retrieve()
                            .toBodilessEntity()
                            .block(REQUEST_TIMEOUT));
            if (redirect == null || redirect.getStatusCode().value() != 302) return Gap.UNAVAILABLE;
            URI location = redirect.getHeaders().getLocation();
            if (location == null) return Gap.UNAVAILABLE;
            target = URI.create(origin).resolve(location);
        } catch (IllegalArgumentException malformed) {
            return Gap.REFUSED;
        } catch (OutlineApiException failure) {
            return OutlineRefusals.isForbidden(failure) ? Gap.REFUSED : Gap.UNAVAILABLE;
        }
        // The signed URL is a capability. Never send the key with it or return the URL in an exception.
        if (!"https".equalsIgnoreCase(target.getScheme())
                || target.getHost() == null
                || target.getRawUserInfo() != null
                || target.getRawFragment() != null
                || !OutlineOriginPolicy.originOf(origin).equals(OutlineOriginPolicy.originOf(target.toASCIIString())))
            return Gap.REFUSED;
        OutlineKeys.Attempt.checkAttempt();
        try {
            return webClient
                    .get()
                    .uri(target)
                    .accept(MediaType.IMAGE_JPEG, MediaType.IMAGE_PNG)
                    .exchangeToMono(OutlineApiClient::readImage)
                    .blockOptional(REQUEST_TIMEOUT)
                    .orElse(Gap.UNAVAILABLE);
        } catch (RuntimeException unavailable) {
            return Gap.UNAVAILABLE;
        }
    }

    private static Mono<ImageRead> readImage(ClientResponse response) {
        if (response.statusCode().value() != 200) return Mono.just(Gap.UNAVAILABLE);
        if (response.headers().contentLength().orElse(0) > ItemParts.MAX_IMAGE_BYTES) return Mono.just(Gap.TOO_LARGE);
        var type = response.headers().contentType().orElse(MediaType.APPLICATION_OCTET_STREAM);
        byte[] signature;
        if (MediaType.IMAGE_PNG.includes(type)) signature = new byte[] {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10};
        else if (MediaType.IMAGE_JPEG.includes(type)) signature = new byte[] {(byte) 0xff, (byte) 0xd8, (byte) 0xff};
        else return Mono.just(Gap.UNSUPPORTED);
        return DataBufferUtils.join(response.body(BodyExtractors.toDataBuffers()), ItemParts.MAX_IMAGE_BYTES)
                .<ImageRead>map(buffer -> {
                    try {
                        int length = buffer.readableByteCount();
                        if (length > ItemParts.MAX_IMAGE_BYTES) return Gap.TOO_LARGE;
                        byte[] bytes = new byte[length];
                        buffer.read(bytes);
                        if (length <= signature.length
                                || !Arrays.equals(signature, 0, signature.length, bytes, 0, signature.length))
                            return Gap.UNAVAILABLE;
                        return new ItemParts.Image(bytes);
                    } finally {
                        DataBufferUtils.release(buffer);
                    }
                })
                .onErrorReturn(DataBufferLimitException.class, Gap.TOO_LARGE);
    }

    /** Exports a document's body as Markdown ({@code documents.export}); {@code null} when Outline responds without a body. */
    public @Nullable String exportDocument(String serverUrl, String token, String documentId) {
        String resolvedUrl = resolveAndValidateServerUrl(serverUrl);
        OutlineResponse<String> body =
                post(resolvedUrl, token, "/api/documents.export", Map.of("id", documentId), EXPORT);
        return body == null ? null : body.data();
    }

    /**
     * Creates a subscription ({@code webhookSubscriptions.create}) posting the given events to
     * {@code deliveryUrl}, signed with {@code signingSecret}; returns its id, or {@code null} when Outline responds without one.
     */
    @Override
    public @Nullable String createWebhookSubscription(
            String serverUrl,
            String token,
            String name,
            String deliveryUrl,
            String signingSecret,
            List<String> events) {
        String resolvedUrl = resolveAndValidateServerUrl(serverUrl);
        OutlineResponse<OutlineWebhookSubscription> body = once(
                resolvedUrl,
                token,
                "/api/webhookSubscriptions.create",
                Map.of("name", name, "url", deliveryUrl, "secret", signingSecret, "events", events),
                WEBHOOK_SUBSCRIPTION,
                REQUEST_TIMEOUT);
        return body == null || body.data() == null ? null : body.data().getId();
    }

    @Override
    public boolean deleteWebhookSubscription(String serverUrl, String token, String subscriptionId) {
        String resolvedUrl = resolveAndValidateServerUrl(serverUrl);
        // One attempt only: every retry must return through the removal's ownership read and durable dispatch permit.
        requireSendable(resolvedUrl, "/api/webhookSubscriptions.delete");
        var response = executeCall(
                resolvedUrl,
                "/api/webhookSubscriptions.delete",
                () -> webClient
                        .post()
                        .uri(resolvedUrl + "/api/webhookSubscriptions.delete")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .bodyValue(Map.of("id", subscriptionId))
                        .retrieve()
                        .toEntity(SubscriptionDeletion.class)
                        .block(REQUEST_TIMEOUT));
        if (response == null) return false;
        SubscriptionDeletion body = response.getBody();
        return response.getStatusCode().value() == 200 && body != null && Boolean.TRUE.equals(body.success());
    }

    private record SubscriptionDeletion(@Nullable Boolean success) {}

    /** A read, which can go out more than once. The caller resolves the address first. */
    <T> T post(
            String resolvedUrl,
            String token,
            String path,
            Object requestBody,
            ParameterizedTypeReference<T> responseType) {
        return reads.read(
                "Outline",
                LONGEST_READ,
                () -> requireSendable(resolvedUrl, path),
                left -> exchange(resolvedUrl, token, path, requestBody, responseType, left));
    }

    /** A write may have arrived even if the answer did not. Only its caller can decide to retry it. */
    private <T> T once(
            String resolvedUrl,
            String token,
            String path,
            Object requestBody,
            ParameterizedTypeReference<T> responseType,
            Duration timeout) {
        requireSendable(resolvedUrl, path);
        return exchange(resolvedUrl, token, path, requestBody, responseType, timeout);
    }

    private void requireSendable(String resolvedUrl, String path) {
        OutlineKeys.Attempt.checkAttempt();
        limits.check(resolvedUrl, path);
    }

    private <T> T exchange(
            String resolvedUrl,
            String token,
            String path,
            Object requestBody,
            ParameterizedTypeReference<T> responseType,
            Duration timeout) {
        Supplier<T> call = () -> webClient
                .post()
                .uri(resolvedUrl + path)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .bodyValue(requestBody)
                .retrieve()
                .bodyToMono(responseType)
                .block(timeout.compareTo(REQUEST_TIMEOUT) < 0 ? timeout : REQUEST_TIMEOUT);
        return executeCall(resolvedUrl, path, call);
    }

    private <T> T executeCall(String resolvedUrl, String path, Supplier<T> call) {
        Instant askedAt = Instant.now();
        try {
            T answer = call.get();
            OutlineKeys.Attempt.observeKey(askedAt, false);
            return answer;
        } catch (WebClientResponseException e) {
            limits.refused(resolvedUrl, path, e);
            int status = e.getStatusCode().value();
            if (OutlineRefusals.refusesKey(e)) OutlineKeys.Attempt.observeKey(askedAt, true);
            log.atDebug()
                    .addKeyValue("event.name", "integration.request.failed")
                    .addKeyValue("integration.kind", "OUTLINE")
                    .addKeyValue("integration.operation", path)
                    .addKeyValue("server.address", URI.create(resolvedUrl).getHost())
                    .addKeyValue("http.response.status_code", status)
                    .addKeyValue("error.type", e.getClass().getName())
                    .log("Outline API request failed");
            throw new OutlineApiException("Outline " + path + " failed (HTTP " + status + ")", e);
        } catch (OutlineApiException e) {
            throw e;
        } catch (Exception e) {
            // Decoding and transport exception text can contain private response or request data.
            log.atDebug()
                    .addKeyValue("event.name", "integration.request.failed")
                    .addKeyValue("integration.kind", "OUTLINE")
                    .addKeyValue("integration.operation", path)
                    .addKeyValue("server.address", URI.create(resolvedUrl).getHost())
                    .addKeyValue("error.type", e.getClass().getName())
                    .log("Outline API request failed");
            throw new OutlineApiException("Could not reach the Outline server", e);
        }
    }

    String resolveAndValidateServerUrl(String serverUrl) {
        if (serverUrl == null || serverUrl.isBlank()) {
            throw new OutlineApiException("An Outline server URL is required", Reason.NO_ADDRESS);
        }
        String trimmed = serverUrl.trim();
        String normalized = trimmed.endsWith("/") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
        if (!originPolicy.allows(normalized)) {
            throw new OutlineApiException(
                    "This Outline address is not approved on this instance. Ask your instance operator to approve it.",
                    Reason.ADDRESS_NOT_APPROVED);
        }
        return normalized;
    }
}
