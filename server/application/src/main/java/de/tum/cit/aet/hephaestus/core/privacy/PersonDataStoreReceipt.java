package de.tum.cit.aet.hephaestus.core.privacy;

import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataContributor;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/** Operational facts only; the account key is erased separately when its administrator is erased. */
public record PersonDataStoreReceipt(
        long count, Instant completedAt, @Nullable Long administratorAccountId) {
    public static Map<String, PersonDataStoreReceipt> read(ObjectMapper mapper, String json) {
        return mapper.readValue(json, new TypeReference<Map<String, PersonDataStoreReceipt>>() {});
    }

    /**
     * Whether an erasure pass still runs the store's step: it has no receipt yet, or it erases current matches of the frozen
     * scope again on every pass. The export reads what such a step will redact by the same rule (#5668).
     */
    static boolean stillRuns(PersonDataContributor store, Map<String, PersonDataStoreReceipt> completed) {
        return !completed.containsKey(store.store()) || !store.selectionMustStayUnchanged();
    }

    public static Map<String, Long> counts(ObjectMapper mapper, String json) {
        Map<String, Long> counts = new LinkedHashMap<>();
        read(mapper, json).forEach((store, receipt) -> counts.put(store, receipt.count()));
        return Map.copyOf(counts);
    }
}
