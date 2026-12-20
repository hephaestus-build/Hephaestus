package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;

/**
 * The upgrade gives each practice version of the previous release its identity (ADR 0130), and the rollback removes
 * the identity again. The rows and their expected identities come from {@code db/practice-identity/}.
 */
@Tag("database")
class PracticeIdentityMigrationTest {
    /** The name without its timestamp, which a rebase can change. */
    private static final String CHANGELOG = "-feat-domain-qualified-practice-identity.xml";

    @Test
    void shouldGiveTheSeededVersionsTheirIdentityAndRollBack() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "practice_identity_migration_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(database, resource("practice-identity.seed.sql"));

        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
            PracticeMigrationFixture.execute(database, resource("practice-identity.expect.sql"));
            assertThat(PracticeMigrationFixture.column(
                            database,
                            "SELECT convalidated FROM pg_constraint WHERE conname = 'ck_practice_version_identity'"))
                    .as("the last change set validates the check on the stored rows")
                    .containsExactly("t");

            // An insert without the new columns still fits, so fixtures written for the previous schema still apply.
            PracticeMigrationFixture.execute(database, """
                    INSERT INTO practice_version(id,workspace_id,practice_id,number,definition)
                    SELECT 979006,workspace_id,practice_id,2,definition FROM practice_version WHERE id=979005;
                    """);
            assertThat(identity(database, 979006)).containsExactly((String) null);
            assertThatThrownBy(() -> PracticeMigrationFixture.execute(database, """
                            UPDATE practice_version SET identity_key = 'local/verify', comparability_class = review_digest
                            WHERE id = 979006"""))
                    .as("local is reserved for the key of a workspace practice")
                    .isInstanceOf(DataAccessException.class);
            assertThatThrownBy(() -> PracticeMigrationFixture.execute(
                            database, "UPDATE practice_version SET identity_key='local/1/2' WHERE id=979003"))
                    .isInstanceOf(DataAccessException.class);

            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
        }
        assertThat(PracticeMigrationFixture.column(database, """
                        SELECT count(*) FROM information_schema.columns
                        WHERE table_name = 'practice_version' AND column_name IN ('identity_key', 'comparability_class')
                        """)).containsExactly("0");
        // The restored baseline guard still lets erasure clear the creator, and still refuses any other change.
        assertThat(PracticeMigrationFixture.column(
                        database, "SELECT created_by_account_id FROM practice_version WHERE id=979003"))
                .containsExactly("979011");
        PracticeMigrationFixture.execute(
                database, "UPDATE practice_version SET created_by_account_id = NULL WHERE id=979003");
        assertThat(PracticeMigrationFixture.column(
                        database, "SELECT created_by_account_id FROM practice_version WHERE id=979003"))
                .containsExactly((String) null);
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(
                        database, "UPDATE practice_version SET number = 3 WHERE id=979006"))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("practice versions are immutable");
    }

    private static List<@Nullable String> identity(TestDatabase database, long id) {
        return PracticeMigrationFixture.column(database, "SELECT identity_key FROM practice_version WHERE id=" + id);
    }

    private static String resource(String name) throws IOException {
        try (InputStream input = Objects.requireNonNull(
                PracticeIdentityMigrationTest.class.getResourceAsStream("/db/practice-identity/" + name))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
