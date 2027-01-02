package de.tum.cit.aet.hephaestus.testconfig;

import java.util.Objects;
import tools.jackson.databind.json.JsonMapper;

/** What the database takes as the meaning of a definition, as the stored versions have it. */
public final class PracticeReviewDigests {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private PracticeReviewDigests() {}

    public static String of(Object definition) {
        return Objects.requireNonNull(PostgreSQLTestContainer.ownerJdbc()
                .queryForObject(
                        "SELECT practice_review_digest(CAST(? AS jsonb))",
                        String.class,
                        JSON.writeValueAsString(definition)));
    }
}
