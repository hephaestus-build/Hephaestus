package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ClassPathResource;

@Tag("database")
class ReviewedItemListenerMigrationTest {
    @ParameterizedTest
    @ValueSource(strings = {"-move-all.xml", "-refactor-reviewed-item-listener.xml"})
    void shouldMoveOnlyWaitingReviewsAcrossThePackageChanges(String before) throws Exception {
        var database = TestDatabaseCleanup.createDatabase(
                "reviewed_item_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", before);
        var seed = new ClassPathResource("db/cutover-seeds/reviewed-item.seed.sql")
                .getContentAsString(StandardCharsets.UTF_8);
        var expect = new ClassPathResource("db/cutover-seeds/reviewed-item.expect.sql")
                .getContentAsString(StandardCharsets.UTF_8);
        PracticeMigrationFixture.execute(database, seed);
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(database, expect))
                .hasStackTraceContaining("The waiting review must reach the new listener with its retry state intact.");
        PostgreSQLTestContainer.migrateDatabase(PostgreSQLTestContainer.asOwner(database), "prod");
        PracticeMigrationFixture.execute(database, expect);
    }
}
