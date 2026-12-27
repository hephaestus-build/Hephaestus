package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.DriverManager;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("database")
class ErasedAddressKindMigrationTest {
    private static final String CHANGELOG = "db/changelog/next/20261225130500-fix-erased-people-stay-off-commits.xml";
    private static final String REQUEST_CHANGELOG =
            "db/changelog/next/20261226132004-fix-running-erasure-knows-its-emails.xml";
    private static final String ADDRESS = "INSERT INTO identity_restriction VALUES ('~hash', 'ERASED_ADDRESS')";
    private static final String KEYS = "SELECT provider_user_key FROM identity_restriction ORDER BY provider_user_key";

    @Test
    void shouldAcceptAHashAndDeleteOnlyHashesInTheRollback() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase("erased_address_kind");
        PracticeMigrationFixture.execute(database, """
                CREATE TABLE identity_restriction (provider_user_key text PRIMARY KEY, kind varchar(16) NOT NULL,
                    CONSTRAINT ck_identity_restriction_kind CHECK (kind IN ('ERASED', 'HIDE_PUBLIC')));
                INSERT INTO identity_restriction VALUES ('1', 'ERASED'), ('2', 'HIDE_PUBLIC');
                """);
        migrateAndRollBack(database, CHANGELOG, () -> {
            PracticeMigrationFixture.execute(database, ADDRESS);
            assertThat(PracticeMigrationFixture.column(database, KEYS)).containsExactlyInAnyOrder("1", "2", "~hash");
        });

        assertThat(PracticeMigrationFixture.column(database, KEYS)).containsExactly("1", "2");
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(database, ADDRESS))
                .hasMessageContaining("ck_identity_restriction_kind");
    }

    @Test
    void shouldLetAHashNameItsErasureAndKeepTheHashInTheRollback() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase("erased_address_request");
        PracticeMigrationFixture.execute(database, """
                CREATE TABLE identity_restriction (provider_user_key text PRIMARY KEY, kind varchar(16) NOT NULL,
                    active_request_id uuid, CONSTRAINT ck_identity_restriction_request
                        CHECK (kind = 'ERASED' OR active_request_id IS NULL));
                INSERT INTO identity_restriction VALUES ('1', 'ERASED', gen_random_uuid()), ('2', 'HIDE_PUBLIC', NULL),
                    ('~hash', 'ERASED_ADDRESS', NULL);
                """);
        String own = "UPDATE identity_restriction SET active_request_id = gen_random_uuid() WHERE kind = '%s'";
        migrateAndRollBack(database, REQUEST_CHANGELOG, () -> {
            PracticeMigrationFixture.execute(database, own.formatted("ERASED_ADDRESS"));
            assertThatThrownBy(() -> PracticeMigrationFixture.execute(database, own.formatted("HIDE_PUBLIC")))
                    .hasMessageContaining("ck_identity_restriction_request");
        });

        assertThat(PracticeMigrationFixture.column(database, KEYS)).containsExactlyInAnyOrder("1", "2", "~hash");
        assertThat(PracticeMigrationFixture.column(
                        database,
                        "SELECT provider_user_key FROM identity_restriction WHERE active_request_id IS NOT NULL"))
                .containsExactly("1");
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(database, own.formatted("ERASED_ADDRESS")))
                .hasMessageContaining("ck_identity_restriction_request");
    }

    private interface Check {
        void run() throws Exception;
    }

    private static void migrateAndRollBack(TestDatabase database, String changelog, Check migrated) throws Exception {
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        changelog,
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            var contexts = new Contexts("prod");
            var labels = new LabelExpression();
            liquibase.update(contexts, labels);
            migrated.run();
            liquibase.rollback(1, contexts, labels);
        }
    }
}
