package de.tum.cit.aet.hephaestus.accounts.privacy;

import static java.util.stream.Collectors.toUnmodifiableMap;

import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataStoreReceipt;
import java.util.Map;
import tools.jackson.databind.ObjectMapper;

/** The rows that each receipt of an erasure counts. Only tests read them as a map. */
public final class PersonDataReceiptCounts {
    private PersonDataReceiptCounts() {}

    public static Map<String, Long> of(ObjectMapper mapper, String completedJson) {
        return PersonDataStoreReceipt.read(mapper, completedJson).entrySet().stream()
                .collect(toUnmodifiableMap(
                        Map.Entry::getKey, receipt -> receipt.getValue().count()));
    }
}
