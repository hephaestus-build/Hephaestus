package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.StillMatchingErasure;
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
     * What an erasure pass still erases with the store's step, or null when the step is done. A step that erases current
     * matches of the frozen scope on every pass erases its whole selection. A receipt covers every row of the selection:
     * also unerased rows, when a server of the previous release ran the step over the whole selection. Without a
     * receipt, a step erases its unerased rows if a Resume left some, and otherwise its whole selection. A step that
     * re-applies its redaction on retry runs over its whole selection again, also with a receipt, and redacts the rows
     * that still name the person (#6208). The export reads
     * what such a step will redact by the same rule (#5668).
     */
    static @Nullable PersonDataSelection stillErases(
            PersonDataContributor store, Map<String, PersonDataStoreReceipt> completed, PersonDataSelection selection) {
        if (!store.selectionMustStayUnchanged()) return selection;
        if (completed.containsKey(store.store())) return reappliesOnRetry(store) ? selection : null;
        return selection.unerased().isEmpty() ? selection : new PersonDataSelection(selection.unerased());
    }

    /** Whether the store's step runs again after its receipt ({@link StillMatchingErasure#reapplyOnRetry()}). */
    static boolean reappliesOnRetry(PersonDataContributor store) {
        return store instanceof StillMatchingErasure stillMatching && stillMatching.reapplyOnRetry();
    }

    public static Map<String, Long> counts(ObjectMapper mapper, String json) {
        Map<String, Long> counts = new LinkedHashMap<>();
        read(mapper, json).forEach((store, receipt) -> counts.put(store, receipt.count()));
        return Map.copyOf(counts);
    }
}
