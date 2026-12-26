package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("database")
class TrialKindMigrationTest {
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldKeepTrialOutcomesAndRefuseAChangeOfKindWhenUpgrading(boolean oldSchema) throws Exception {
        String name = "trial_kind_" + UUID.randomUUID().toString().replace("-", "");
        var database = TestDatabaseCleanup.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        if (oldSchema) PracticeMigrationFixture.upgradeBefore(owner, "prod", "-feat-trial-is-its-own-kind.xml");
        else PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        PracticeMigrationFixture.execute(owner, seed("trial-kind.seed.sql"));

        PostgreSQLTestContainer.migrateDatabase(owner, "prod");

        PracticeMigrationFixture.execute(owner, seed("trial-kind.expect.sql"));
        refuse(owner, "origin='REQUEST'", 1, "ck_review_trial_kind");
        refuse(owner, "origin='TRIAL'", 4, "ck_review_trial_kind");
        refuse(owner, "kind='ITEM', origin='REQUEST'", 1, "a review keeps its kind");
        refuse(owner, "kind='TRIAL', origin='TRIAL'", 4, "a review keeps its kind");
    }

    private static void refuse(TestDatabase owner, String change, int row, String message) {
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(
                        owner,
                        "UPDATE review SET " + change
                                + " WHERE workspace_id=975601 AND id='00000000-0000-4000-8000-00000097560" + row + "'"))
                .hasStackTraceContaining(message);
    }

    private static String seed(String filename) throws Exception {
        try (var input = Objects.requireNonNull(
                TrialKindMigrationTest.class.getResourceAsStream("/db/cutover-seeds/" + filename))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
