package de.tum.cit.aet.hephaestus.platform.privacy;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Operational facts only; the account key is erased separately when its administrator is erased.
 *
 * @param organizations the selected rows of each organization, if the store reaches more than the one of the request
 */
public record PersonDataStoreReceipt(
        long count,
        Instant completedAt,
        @Nullable Long administratorAccountId,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) Map<Long, Long> organizations) {
    public PersonDataStoreReceipt(long count, Instant completedAt, @Nullable Long administratorAccountId) {
        this(count, completedAt, administratorAccountId, Map.of());
    }

    public PersonDataStoreReceipt {
        // JSON without the property binds null.
        organizations = organizations == null ? Map.of() : Map.copyOf(organizations);
    }

    public static Map<String, PersonDataStoreReceipt> read(ObjectMapper mapper, String json) {
        return mapper.readValue(json, new TypeReference<Map<String, PersonDataStoreReceipt>>() {});
    }
}
