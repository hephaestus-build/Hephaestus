package de.tum.cit.aet.hephaestus.connections.integrations.outline.client;

import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Access;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.CollectionAccess;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.Comparison;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.Deletion;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.GroupAccess;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.Person;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.PersonAccess;
import de.tum.cit.aet.hephaestus.connections.integrations.calls.ProviderReads;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.OutlineApiException;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.OutlineApiException.Reason;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.client.model.OutlineApiKey;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.client.model.OutlineAuth;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.client.model.OutlineCollectionModel;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.client.model.OutlineComment;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.client.model.OutlineDocumentModel;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.client.model.OutlineNavigationNode;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.client.model.OutlineRevision;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.client.model.OutlineRevisionDetail;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.client.model.OutlineTeam;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.client.model.OutlineUser;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.client.model.OutlineWebhookSubscription;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.credential.OutlineApiKeyClient;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.webhook.OutlineWebhookClient;
import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;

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

    private static final int PAGE_LIMIT = 100;

    static final int MAX_PAGES = 1000;

    // Envelope shapes, one per call. Explicit ParameterizedTypeReferences because the {data,pagination}
    // wrapper is generic — the generated models describe only the inner data payload.
    private static final ParameterizedTypeReference<OutlineResponse<OutlineAuth>> AUTH_INFO =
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

    private static final ParameterizedTypeReference<OutlineResponse<Memberships>> MEMBERSHIPS =
            new ParameterizedTypeReference<>() {};

    /** With 99 new rows on each page, a longer list is not read. */
    private static final int MAX_MEMBERSHIP_PAGES = 50;

    private static final Pattern PERMISSION = Pattern.compile("[a-z_]{1,32}");

    /** One row of a membership list. Each list of Outline fills the fields of its own kind. */
    private record Membership(
            @Nullable String id,
            @Nullable String userId,
            @Nullable String groupId,
            @Nullable String collectionId,
            @Nullable String permission) {}

    private record NamedGroup(@Nullable String id, @Nullable String name) {}

    /** Outline 0.80 renamed {@code collectionGroupMemberships} to {@code groupMemberships} and still sends both. */
    private record Memberships(
            @Nullable List<@Nullable Membership> memberships,
            @Nullable List<@Nullable Membership> groupMemberships,
            @Nullable List<@Nullable Membership> collectionGroupMemberships,
            @Nullable List<@Nullable NamedGroup> groups) {
        @Nullable
        List<@Nullable Membership> ofGroups() {
            return groupMemberships != null ? groupMemberships : collectionGroupMemberships;
        }
    }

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
            @Nullable String userId) {}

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
        return new OutlineIdentity(
                Objects.requireNonNull(team.getId()), team.getName(), user == null ? null : user.getId());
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

    List<OutlineComment> comments(String server, String token, String document, PageReader pages) {
        return children(
                server,
                token,
                document,
                pages,
                "comments.list",
                OutlineComment::getId,
                new ParameterizedTypeReference<>() {});
    }

    Optional<Comparison> compare(Access access, String token, String reader, String document, UUID from, UUID to) {
        String url = resolveAndValidateServerUrl(access.serverUrl());
        var auth = post(url, token, "/api/auth.info", Map.of(), AUTH_INFO);
        if (auth == null
                || auth.data() == null
                || auth.data().getTeam() == null
                || !access.teamId().equals(auth.data().getTeam().getId())) return Optional.empty();
        var user = auth.data().getUser();
        if (user == null
                || !reader.equals(user.getId())
                || user.getDeletedAt() != null
                || !Boolean.FALSE.equals(user.getIsSuspended())) return Optional.empty();
        return switch (user.getRole()) {
            case ADMIN, MEMBER, VIEWER ->
                revisionText(url, token, document, from)
                        .flatMap(before ->
                                revisionText(url, token, document, to).map(after -> new Comparison(before, after)));
            case null, default -> Optional.empty();
        };
    }

    private Optional<String> revisionText(String url, String token, String document, UUID id) {
        OutlineResponse<OutlineRevisionDetail> response = post(
                url, token, "/api/revisions.info", Map.of("id", id.toString()), new ParameterizedTypeReference<>() {});
        if (response == null || response.data() == null) return Optional.empty();
        var row = response.data();
        if (!id.toString().equals(row.getId()) || !document.equals(row.getDocumentId()) || row.getDeletedAt() != null)
            return Optional.empty();
        return Optional.ofNullable(row.getText()).filter(text -> text.length() <= 1_048_576 && text.indexOf(0) < 0);
    }

    List<OutlineRevision> revisions(String server, String token, String document, PageReader pages) {
        return children(
                server,
                token,
                document,
                pages,
                "revisions.list",
                OutlineRevision::getId,
                new ParameterizedTypeReference<>() {});
    }

    /** The people and the groups that a collection names. An answer that Outline did not complete fails. */
    CollectionAccess collectionAccess(String server, String token, String collection, PageReader pages) {
        String url = resolveAndValidateServerUrl(server);
        var names = new HashMap<String, String>();
        var people = new ArrayList<PersonAccess>();
        for (var row : memberships(url, token, "collections.memberships", collection, pages, names)) {
            requireCollection(row, collection);
            people.add(new PersonAccess(memberId(row.userId()), permission(row)));
        }
        var groups = new ArrayList<GroupAccess>();
        for (var row : memberships(url, token, "collections.group_memberships", collection, pages, names)) {
            requireCollection(row, collection);
            String group = memberId(row.groupId());
            String name = names.get(group);
            if (name == null || name.isBlank() || name.length() > 255 || name.indexOf(0) >= 0)
                throw new OutlineApiException("Outline named no group for a membership");
            groups.add(new GroupAccess(group, name, permission(row)));
        }
        return new CollectionAccess(List.copyOf(people), List.copyOf(groups));
    }

    List<String> groupMembers(String server, String token, String group, PageReader pages) {
        String url = resolveAndValidateServerUrl(server);
        var subjects = new LinkedHashSet<String>();
        for (var row : memberships(url, token, "groups.memberships", group, pages, new HashMap<>())) {
            if (row.groupId() != null && !group.equals(row.groupId()))
                throw new OutlineApiException("Outline returned a membership of another group");
            subjects.add(memberId(row.userId()));
        }
        return List.copyOf(subjects);
    }

    private static void requireCollection(Membership row, String collection) {
        if (row.collectionId() != null && !collection.equals(row.collectionId()))
            throw new OutlineApiException("Outline returned a membership of another collection");
    }

    private static String memberId(@Nullable String value) {
        if (value == null || value.isBlank() || value.length() > 64 || value.indexOf(0) >= 0)
            throw new OutlineApiException("Invalid Outline membership identifier");
        return value;
    }

    private static String permission(Membership row) {
        String permission = row.permission();
        if (permission == null || !PERMISSION.matcher(permission).matches())
            throw new OutlineApiException("Invalid Outline membership permission");
        return permission;
    }

    /**
     * Overlap by one, as {@link #children}: the lists have no total, and only the overlap shows a row that moved
     * during the read.
     */
    private List<Membership> memberships(
            String url, String token, String method, String id, PageReader pages, Map<String, String> groupNames) {
        var rows = new LinkedHashMap<String, Membership>();
        for (int page = 0; page < MAX_MEMBERSHIP_PAGES; page++) {
            Map<String, Object> request = Map.of("id", id, "offset", page * (PAGE_LIMIT - 1), "limit", PAGE_LIMIT);
            var body = pages.read(() -> post(url, token, "/api/" + method, request, MEMBERSHIPS));
            var data = body == null ? null : body.data();
            var part = data == null
                    ? null
                    : method.equals("collections.memberships") ? data.memberships() : data.ofGroups();
            if (data == null || part == null) throw new OutlineApiException("Outline " + method + " returned no data");
            if (data.groups() != null) {
                for (var group : data.groups()) {
                    if (group != null && group.id() != null && group.name() != null)
                        groupNames.put(group.id(), group.name());
                }
            }
            var first = part.isEmpty() ? null : part.getFirst();
            if (part.size() > PAGE_LIMIT
                    || (page > 0 && (first == null || !rows.lastEntry().getKey().equals(first.id()))))
                throw new OutlineApiException("The Outline membership page changed during the read");
            for (int i = page == 0 ? 0 : 1; i < part.size(); i++) {
                var row = part.get(i);
                var key = row == null ? null : row.id();
                if (row == null || key == null || key.isBlank() || rows.putIfAbsent(key, row) != null)
                    throw new OutlineApiException("Invalid Outline membership identifier");
            }
            if (part.size() < PAGE_LIMIT) return List.copyOf(rows.values());
        }
        throw new OutlineApiException("Outline membership list exceeded the page limit");
    }

    /** Overlap by one. A shifted boundary or duplicate makes the list unsuitable for a deletion sweep. */
    private <T> List<T> children(
            String server,
            String token,
            String document,
            PageReader pages,
            String method,
            Function<T, @Nullable String> id,
            ParameterizedTypeReference<OutlineResponse<List<T>>> response) {
        var url = resolveAndValidateServerUrl(server);
        var rows = new LinkedHashMap<String, T>();
        for (int page = 0; page < 5; page++) {
            var params = new HashMap<String, Object>();
            params.put("documentId", document);
            params.put("offset", page * (PAGE_LIMIT - 1));
            params.put("limit", PAGE_LIMIT);
            params.put("sort", "createdAt");
            params.put("direction", "DESC");
            if (method.equals("comments.list")) params.put("includeAnchorText", true);
            var part = OutlineResponse.requirePage(
                    pages.read(() -> post(url, token, "/api/" + method, params, response)), method);
            if (part.size() > PAGE_LIMIT
                    || (page > 0
                            && (part.isEmpty() || !rows.lastEntry().getValue().equals(part.getFirst()))))
                throw new OutlineApiException("The Outline activity page changed during the read");
            for (int i = page == 0 ? 0 : 1; i < part.size(); i++) {
                var row = part.get(i);
                var key = row == null ? null : id.apply(row);
                if (row == null || key == null || key.isBlank() || rows.putIfAbsent(key, row) != null)
                    throw new OutlineApiException("Invalid Outline activity identifier");
            }
            if (part.size() < PAGE_LIMIT) return List.copyOf(rows.values());
        }
        throw new OutlineApiException("Outline activity exceeded the page limit");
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
                all.add(new Subscription(row.getId(), row.getName(), row.getUrl(), row.getEnabled()));
            if (pageData.size() < PAGE_LIMIT) {
                return all;
            }
        }
        throw new OutlineApiException("Outline subscription listing exceeded its page limit");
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

    private <T> T post(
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

    private String resolveAndValidateServerUrl(String serverUrl) {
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
