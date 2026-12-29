package de.tum.cit.aet.hephaestus.connections.provider.outline.client;

import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Access;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineApiException;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.TransientFailures;
import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import tools.jackson.databind.json.JsonMapper;

/** Reads with the key of the grant, and tells the connection whether Outline accepted that key. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true", matchIfMissing = false)
class GrantedOutlineContent implements OutlineContent {
    private static final Logger log = LoggerFactory.getLogger(GrantedOutlineContent.class);
    private final OutlineKeys keys;
    private final OutlineApiClient client;

    @Override
    public Catalog catalog(Access access, CatalogMode mode) {
        try {
            return read(access, key -> {
                String url = access.serverUrl();
                var rows = mode instanceof Person person
                        ? client.listCollections(url, key, person)
                        : client.listCollections(url, key, waits(mode));
                String origin = OutlineOriginPolicy.originOf(url);
                return new Entries(rows.stream()
                        .map(row -> new Entry(
                                row.getId(),
                                origin,
                                row.getName(),
                                row.getUrlId(),
                                row.getColor(),
                                row.getIcon(),
                                row.getDescription(),
                                switch (row.getPermission()) {
                                    case READ, READ_WRITE -> row.getPermission().getValue();
                                    case null, default -> null;
                                },
                                row.getArchivedAt(),
                                row.getDeletedAt()))
                        .toList());
            });
        } catch (OutlineApiException failure) {
            return failed(failure);
        }
    }

    @Override
    public Deletion collectionDeleted(Access access, String id, Mode mode) {
        try {
            return waits(mode).read(() -> read(access, key -> client.collectionDeleted(access.serverUrl(), key, id)));
        } catch (OutlineApiException failure) {
            log.warn(
                    "outline.sync: could not confirm deletion for workspaceId={}, collectionId={}: {}",
                    access.workspaceId(),
                    id,
                    failure.getClass().getSimpleName());
            return Deletion.UNKNOWN;
        }
    }

    @Override
    public Content text(Access access, Part part, String id, Mode mode) {
        var waits = waits(mode);
        String url = access.serverUrl();
        try {
            return switch (part) {
                case DOCUMENTS -> read(access, key -> json(client.listDocuments(url, key, id, waits)));
                case ARCHIVE -> read(access, key -> json(client.listArchivedDocuments(url, key, id, waits)));
                case TREE -> waits.read(() -> read(access, key -> json(client.listCollectionDocuments(url, key, id))));
                case DOCUMENT, READABLE_DOCUMENT ->
                    waits.read(() -> read(
                            access,
                            key -> (part == Part.DOCUMENT
                                            ? client.getDocumentInfo(url, key, id)
                                            : client.findReadableDocument(url, key, id))
                                    .<Content>map(GrantedOutlineContent::json)
                                    .orElse(Absent.INSTANCE)));
                case MARKDOWN ->
                    waits.read(() -> read(
                            access,
                            key -> Optional.ofNullable(client.exportDocument(url, key, id))
                                    .map(Text::new)
                                    .orElseThrow(() -> new OutlineApiException("Outline returned no document text"))));
            };
        } catch (OutlineApiException failure) {
            return failed(failure);
        }
    }

    private static LimitWaits waits(CatalogMode mode) {
        return mode == Mode.JOB ? LimitWaits.JOB : LimitWaits.DELIVERY;
    }

    private <T> T read(Access access, Function<String, T> request) {
        return OutlineKeys.Attempt.call(keys, access, () -> {
            var key = keys.keyOf(access)
                    .orElseThrow(() ->
                            new EntityNotFoundException("Outline connection", Long.toString(access.workspaceId())));
            return request.apply(key.token());
        });
    }

    private static Failed failed(OutlineApiException failure) {
        return new Failed(
                failure.getCause() instanceof WebClientResponseException
                        ? "Outline answered with an error"
                        : Objects.requireNonNullElse(failure.getMessage(), "Outline API call failed"),
                TransientFailures.isTransient(failure));
    }

    private static Text json(Object value) {
        return new Text(JsonMapper.shared().writeValueAsString(value));
    }
}
