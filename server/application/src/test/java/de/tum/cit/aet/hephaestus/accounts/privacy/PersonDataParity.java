package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.platform.privacy.PersonRequest;
import java.time.Instant;
import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** Compare the stored file, the direct projections and all rows of the two seeded people without logging their data. */
final class PersonDataParity {
    private PersonDataParity() {}

    /**
     * The two reads use the same IDs and source times. Only the download's generation time can differ.
     * Compare serialized objects because JsonNode equality ignores the order of object fields.
     */
    static void sameFile(JsonNode expected, JsonNode actual) {
        assertThat(document(actual).equals(document(expected)))
                .as(
                        "same serialized fields, values, missing fields and row order for schema %s",
                        expected.path("schemaVersion").asString())
                .isTrue();
    }

    private static String document(JsonNode file) {
        var document = (ObjectNode) file.deepCopy();
        Instant.parse(document.required("generatedAt").asString());
        document.put("generatedAt", Instant.EPOCH.toString());
        return document.toString();
    }

    /** Keep each key's rows separate. A missing row differs from a row whose fields are all null. */
    record Effects(String receipts, List<List<String>> affected, List<List<String>> other) {
        static Effects read(
                PersonRequest request, PersonErasureAllStoresFixture affected, PersonErasureAllStoresFixture other) {
            return new Effects(request.getCompletedJson(), affected.snapshot(), other.snapshot());
        }

        void assertUnchanged(Effects next) {
            assertThat(receipts.equals(next.receipts))
                    .as("all store receipts, including actor and time")
                    .isTrue();
            sameRows("the person", affected, next.affected);
            sameRows("the other person", other, next.other);
        }

        private static void sameRows(String subject, List<List<String>> expected, List<List<String>> actual) {
            assertThat(actual.size())
                    .as("number of seeded keys for %s", subject)
                    .isEqualTo(expected.size());
            for (int i = 0; i < expected.size(); i++) {
                assertThat(actual.get(i).stream()
                                .sorted()
                                .toList()
                                .equals(expected.get(i).stream().sorted().toList()))
                        .as("all columns at seeded key %d for %s", i, subject)
                        .isTrue();
            }
        }
    }
}
