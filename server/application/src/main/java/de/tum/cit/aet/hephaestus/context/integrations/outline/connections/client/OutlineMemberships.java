package de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client;

import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineApiException;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.CollectionAccess;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.DocumentUser;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.GroupAccess;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.PersonAccess;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.springframework.core.ParameterizedTypeReference;

final class OutlineMemberships {
    private OutlineMemberships() {}

    // The generated Pagination omits total. Membership replacement requires Outline's exact count.
    private record Pagination(
            @Nullable Integer offset,
            @Nullable Integer limit,
            @Nullable Integer total) {}

    private record Page<T>(@Nullable T data, @Nullable Pagination pagination) {}

    private record Membership(
            @Nullable String id,
            @Nullable String userId,
            @Nullable String groupId,
            @Nullable String collectionId,
            @Nullable String documentId,
            @Nullable String permission) {}

    private record Group(@Nullable String id, @Nullable String name) {}

    private record Memberships(
            @Nullable List<Membership> memberships,
            @Nullable List<Membership> groupMemberships,
            @Nullable List<Group> groups) {}

    private record User(
            @Nullable String id,
            @Nullable Boolean isSuspended,
            @Nullable Instant deletedAt,
            @Nullable String role) {}

    private static final ParameterizedTypeReference<Page<Memberships>> MEMBERSHIPS =
            new ParameterizedTypeReference<>() {};
    private static final ParameterizedTypeReference<Page<List<User>>> USERS = new ParameterizedTypeReference<>() {};

    static CollectionAccess collectionAccess(
            OutlineApiClient client,
            String server,
            String token,
            String collection,
            OutlineApiClient.PageReader pages) {
        return memberships(client, server, token, "collections", collection, pages);
    }

    static CollectionAccess memberships(
            OutlineApiClient client,
            String server,
            String token,
            String resource,
            String id,
            OutlineApiClient.PageReader pages) {
        var url = client.resolveAndValidateServerUrl(server);
        var people = new ArrayList<PersonAccess>();
        var subjects = new HashSet<String>();
        for (var row : list(
                client,
                url,
                token,
                resource + ".memberships",
                Map.of("id", id),
                pages,
                MEMBERSHIPS,
                Memberships::memberships,
                Membership::id)) {
            requireResource(resource, id, row);
            String subject = requireId(row.userId());
            if (!subjects.add(subject)) throw invalid();
            people.add(new PersonAccess(subject, permission(row)));
        }
        var groups = new ArrayList<GroupAccess>();
        var names = new HashMap<String, String>();
        for (var row : list(
                client,
                url,
                token,
                resource + ".group_memberships",
                Map.of("id", id),
                pages,
                MEMBERSHIPS,
                data -> {
                    if (data.groups() != null)
                        for (var group : data.groups()) {
                            if (group == null
                                    || group.name() == null
                                    || group.name().isBlank()
                                    || group.name().length() > 255
                                    || group.name().indexOf(0) >= 0) throw invalid();
                            var old = names.put(requireId(group.id()), group.name());
                            if (old != null && !old.equals(group.name())) throw invalid();
                        }
                    return data.groupMemberships();
                },
                Membership::id)) {
            requireResource(resource, id, row);
            var group = requireId(row.groupId());
            var name = names.remove(group);
            if (name == null) throw invalid();
            groups.add(new GroupAccess(group, name, permission(row)));
        }
        return new CollectionAccess(List.copyOf(people), List.copyOf(groups));
    }

    private static void requireResource(String resource, String id, Membership row) {
        if (resource.equals("collections")
                ? !id.equals(row.collectionId()) || row.documentId() != null
                : !id.equals(row.documentId()) || row.collectionId() != null) throw invalid();
    }

    static List<String> groupMembers(
            OutlineApiClient client, String server, String token, String group, OutlineApiClient.PageReader pages) {
        var users = new ArrayList<String>();
        for (var row : list(
                client,
                client.resolveAndValidateServerUrl(server),
                token,
                "groups.memberships",
                Map.of("id", group),
                pages,
                MEMBERSHIPS,
                Memberships::groupMemberships,
                Membership::userId)) {
            if (!group.equals(row.groupId())) throw invalid();
            users.add(requireId(row.userId()));
        }
        return List.copyOf(users);
    }

    static List<DocumentUser> documentUsers(
            OutlineApiClient client,
            String server,
            String token,
            String document,
            @Nullable String user,
            OutlineApiClient.PageReader pages) {
        Map<String, String> filter = user == null ? Map.of("id", document) : Map.of("id", document, "userId", user);
        var result = new ArrayList<DocumentUser>();
        for (var row : list(
                client,
                client.resolveAndValidateServerUrl(server),
                token,
                "documents.users",
                filter,
                pages,
                USERS,
                data -> data,
                User::id)) {
            var id = requireId(row.id());
            if ((user != null && !user.equals(id)) || row.isSuspended() == null) throw invalid();
            if (row.isSuspended() || row.deletedAt() != null) continue;
            result.add(new DocumentUser(
                    id,
                    switch (row.role()) {
                        case "admin", "member", "viewer" -> false;
                        case "guest" -> true;
                        case null, default -> throw invalid();
                    }));
        }
        return List.copyOf(result);
    }

    private static String requireId(@Nullable String id) {
        if (id == null || id.isBlank() || id.length() > 64 || id.indexOf(0) >= 0) throw invalid();
        return id;
    }

    private static String permission(Membership row) {
        return switch (row.permission()) {
            case "admin", "read", "read_write" -> row.permission();
            case null, default -> throw invalid();
        };
    }

    private static OutlineApiException invalid() {
        return new OutlineApiException("Outline returned incomplete or inconsistent memberships.");
    }

    /** Overlap by one to detect rows that moved across pages, even if the total did not change. */
    private static <D, R> List<R> list(
            OutlineApiClient client,
            String url,
            String token,
            String method,
            Map<String, String> filter,
            OutlineApiClient.PageReader pages,
            ParameterizedTypeReference<Page<D>> type,
            Function<D, @Nullable List<R>> extract,
            Function<R, @Nullable String> key) {
        var rows = new LinkedHashMap<String, R>();
        int total = -1;
        int limit = OutlineApiClient.PAGE_LIMIT;
        for (int page = 0; page < 50; page++) {
            int offset = page * (limit - 1);
            var request = new HashMap<String, Object>(filter);
            request.put("offset", offset);
            request.put("limit", limit);
            var body = pages.read(() -> client.post(url, token, "/api/" + method, request, type));
            if (body == null || body.data() == null || body.pagination() == null) throw invalid();
            var meta = body.pagination();
            var part = extract.apply(body.data());
            if (part == null
                    || meta.offset() == null
                    || meta.offset() != offset
                    || meta.limit() == null
                    || meta.limit() != limit
                    || meta.total() == null
                    || meta.total() < offset
                    || (total >= 0 && total != meta.total())
                    || part.size() != Math.min(limit, meta.total() - offset)) throw invalid();
            total = meta.total();
            if (page > 0 && (part.isEmpty() || !rows.lastEntry().getValue().equals(part.getFirst()))) throw invalid();
            for (int i = page == 0 ? 0 : 1; i < part.size(); i++) {
                var row = part.get(i);
                if (row == null || rows.putIfAbsent(requireId(key.apply(row)), row) != null) throw invalid();
            }
            if (rows.size() == total) return List.copyOf(rows.values());
        }
        throw new OutlineApiException("The Outline membership list exceeded the page limit.");
    }
}
