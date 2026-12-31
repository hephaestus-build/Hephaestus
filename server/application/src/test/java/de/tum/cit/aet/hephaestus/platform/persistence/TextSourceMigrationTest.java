package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("database")
class TextSourceMigrationTest {
    private static final String MIGRATION = "-refactor-one-table-for-the-sources-of-a-text.xml";
    private static final String DIGEST = "SELECT feedback_content_digest('00000000-0000-0000-0000-000000976841')";

    @Test
    void shouldSelectTheSameCitationsForExport() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "sources_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", MIGRATION);
        PracticeMigrationFixture.execute(database, PracticeMigrationFixture.withTheToolOfItems(database, sql("seed")));
        String exported = """
            SELECT jsonb_build_array(id,workspace_id,feedback_id,person_account_id,result_id,problem_id,ordinal)::text
            FROM %s WHERE workspace_id=976801 AND person_account_id=976803 ORDER BY id
            """;
        var citations = PracticeMigrationFixture.column(database, exported.formatted("feedback_basis"));
        assertThat(citations).hasSize(1);
        PostgreSQLTestContainer.migrateDatabase(database, "prod");
        assertThat(PracticeMigrationFixture.column(database, exported.formatted("text_source")))
                .isEqualTo(citations);
    }

    @Test
    void shouldKeepTheSourcesAndTheDigestOfTheFeedback() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "sources_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", MIGRATION);
        PracticeMigrationFixture.execute(database, PracticeMigrationFixture.withTheToolOfItems(database, sql("seed")));
        var digest = PracticeMigrationFixture.column(database, DIGEST);
        assertThat(digest).singleElement().isNotNull();

        PostgreSQLTestContainer.migrateDatabase(database, "prod");
        PracticeMigrationFixture.execute(database, sql("expect"));
        assertThat(PracticeMigrationFixture.column(database, DIGEST)).isEqualTo(digest);
    }

    private static String sql(String part) throws IOException {
        try (var input = Objects.requireNonNull(
                TextSourceMigrationTest.class.getResourceAsStream("/db/cutover-seeds/text-sources." + part + ".sql"))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
