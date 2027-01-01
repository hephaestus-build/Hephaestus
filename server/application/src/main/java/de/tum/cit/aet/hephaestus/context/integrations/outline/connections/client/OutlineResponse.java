package de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client;

import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.model.OutlineDocumentModel;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.model.OutlinePagination;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineApiException;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Outline's uniform response wrapper. Every Outline RPC answers with {@code {data, pagination, policies}}
 * (and, on some calls, {@code ok}/{@code status}); the vendor models generated from Outline's OpenAPI spec
 * describe the {@code data} payload, never this envelope. The envelope is transport shape, so it is the one
 * record the Outline client hand-writes: the generated {@link OutlinePagination} carries the list cursor,
 * and unknown envelope siblings ({@code policies}, {@code ok}, {@code status}) are dropped by the client
 * WebClient's tolerant Jackson decoder ({@code FAIL_ON_UNKNOWN_PROPERTIES} disabled), not by an annotation.
 *
 * @param <T> the {@code data} payload — a single vendor model (e.g. {@code OutlineDocument}) or a
 *            {@code List} of them, selected per call via a {@code ParameterizedTypeReference}.
 */
public record OutlineResponse<T>(@Nullable T data, @Nullable OutlinePagination pagination) {
    /** The place of the last document that is newer than {@code time}, or -1. */
    static int lastNewer(List<OutlineDocumentModel> pageData, @Nullable Instant time) {
        for (int row = pageData.size() - 1; row >= 0; row--) {
            if (time != null && isNewer(pageData.get(row), time)) return row;
        }
        return -1;
    }

    static boolean isNewer(OutlineDocumentModel document, Instant time) {
        return document.getCreatedAt() != null && document.getCreatedAt().isAfter(time);
    }

    static OutlineApiException pageCapExhausted(String call, String collectionId, int collected) {
        return new OutlineApiException(
                "Outline %s exceeded the %d-page cap for collection %s after %d documents. Hephaestus does not sync a truncated list."
                        .formatted(call, OutlineApiClient.MAX_PAGES, collectionId, collected));
    }

    /** A truncated list must stop the sweep. It cannot say which documents are gone. */
    static <T> List<T> requirePage(@Nullable OutlineResponse<List<T>> body, String call) {
        if (body == null || body.data() == null) throw new OutlineApiException("Outline " + call + " returned no data");
        return body.data();
    }
}
