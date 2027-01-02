package de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client;

import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.model.OutlineComment;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.model.OutlineRevision;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.model.OutlineRevisionDetail;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Access;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineApiException;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Comparison;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.springframework.core.ParameterizedTypeReference;

/** What people said on a document of Outline, and its earlier versions. */
final class OutlineActivity {
    private OutlineActivity() {}

    static List<OutlineComment> comments(
            OutlineApiClient client, String server, String token, String document, OutlineApiClient.PageReader pages) {
        return children(
                client,
                server,
                token,
                document,
                pages,
                "comments.list",
                OutlineComment::getId,
                new ParameterizedTypeReference<>() {});
    }

    static Optional<Comparison> compare(
            OutlineApiClient client, Access access, String token, String document, UUID from, UUID to) {
        String url = client.resolveAndValidateServerUrl(access.serverUrl());
        var auth = client.post(url, token, "/api/auth.info", Map.of(), OutlineApiClient.AUTH_INFO);
        if (auth == null
                || auth.data() == null
                || auth.data().getTeam() == null
                || !access.teamId().equals(auth.data().getTeam().getId())) return Optional.empty();
        var user = auth.data().getUser();
        if (user == null
                || user.getId() == null
                || user.getId().isBlank()
                || user.getDeletedAt() != null
                || !Boolean.FALSE.equals(user.getIsSuspended())) return Optional.empty();
        return switch (user.getRole()) {
            case ADMIN, MEMBER, VIEWER ->
                revisionText(client, url, token, document, from)
                        .flatMap(before -> revisionText(client, url, token, document, to)
                                .map(after -> new Comparison(before, after)));
            case null, default -> Optional.empty();
        };
    }

    private static Optional<String> revisionText(
            OutlineApiClient client, String url, String token, String document, UUID id) {
        OutlineResponse<OutlineRevisionDetail> response = client.post(
                url, token, "/api/revisions.info", Map.of("id", id.toString()), new ParameterizedTypeReference<>() {});
        if (response == null || response.data() == null) return Optional.empty();
        var row = response.data();
        if (!id.toString().equals(row.getId()) || !document.equals(row.getDocumentId()) || row.getDeletedAt() != null)
            return Optional.empty();
        return Optional.ofNullable(row.getText()).filter(text -> text.length() <= 1_048_576 && text.indexOf(0) < 0);
    }

    static List<OutlineRevision> revisions(
            OutlineApiClient client, String server, String token, String document, OutlineApiClient.PageReader pages) {
        return children(
                client,
                server,
                token,
                document,
                pages,
                "revisions.list",
                OutlineRevision::getId,
                new ParameterizedTypeReference<>() {});
    }

    /** Overlap by one. A shifted boundary or duplicate makes the list unsuitable for a deletion sweep. */
    private static <T> List<T> children(
            OutlineApiClient client,
            String server,
            String token,
            String document,
            OutlineApiClient.PageReader pages,
            String method,
            Function<T, @Nullable String> id,
            ParameterizedTypeReference<OutlineResponse<List<T>>> response) {
        var url = client.resolveAndValidateServerUrl(server);
        var rows = new LinkedHashMap<String, T>();
        for (int page = 0; page < 5; page++) {
            var params = new HashMap<String, Object>();
            params.put("documentId", document);
            params.put("offset", page * (OutlineApiClient.PAGE_LIMIT - 1));
            params.put("limit", OutlineApiClient.PAGE_LIMIT);
            params.put("sort", "createdAt");
            params.put("direction", "DESC");
            if (method.equals("comments.list")) params.put("includeAnchorText", true);
            var part = OutlineResponse.requirePage(
                    pages.read(() -> client.post(url, token, "/api/" + method, params, response)), method);
            if (part.size() > OutlineApiClient.PAGE_LIMIT
                    || (page > 0
                            && (part.isEmpty() || !rows.lastEntry().getValue().equals(part.getFirst()))))
                throw new OutlineApiException("The Outline activity page changed during the read");
            for (int i = page == 0 ? 0 : 1; i < part.size(); i++) {
                var row = part.get(i);
                var key = row == null ? null : id.apply(row);
                if (row == null || key == null || key.isBlank() || rows.putIfAbsent(key, row) != null)
                    throw new OutlineApiException("Invalid Outline activity identifier");
            }
            if (part.size() < OutlineApiClient.PAGE_LIMIT) return List.copyOf(rows.values());
        }
        throw new OutlineApiException("Outline activity exceeded the page limit");
    }
}
