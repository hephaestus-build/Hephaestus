package de.tum.cit.aet.hephaestus.core.privacy;

import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataSelection;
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
     * What an erasure pass still erases with the store's step, or null when the step is done. A step without a receipt,
     * or one that erases current matches of the frozen scope on every pass, erases its whole selection. A step with a
     * receipt erased its earlier rows in the receipt's transaction, so it erases only the rows that a Resume added after
     * it. The export reads what such a step will redact by the same rule (#5668).
     */
    static @Nullable PersonDataSelection stillErases(
            PersonDataContributor store, Map<String, PersonDataStoreReceipt> completed, PersonDataSelection selection) {
        if (!completed.containsKey(store.store()) || !store.selectionMustStayUnchanged()) return selection;
        return selection.unerased().isEmpty() ? null : new PersonDataSelection(selection.unerased());
    }

    public static Map<String, Long> counts(ObjectMapper mapper, String json) {
        Map<String, Long> counts = new LinkedHashMap<>();
        read(mapper, json).forEach((store, receipt) -> counts.put(store, receipt.count()));
        return Map.copyOf(counts);
    }
}
