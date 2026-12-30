package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.DriverManager;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.LiquibaseException;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

/** A challenge may start without an account for sign-in only. */
@Tag("database")
class PasskeySignInMigrationTest {
    private static final String CHANGELOG = "-feat-sign-in-with-a-passkey.xml";
    private static final String ROWS =
            "SELECT purpose || ':' || coalesce(account_id::text, '-') FROM passkey_challenge ORDER BY purpose";

    @Test
    void shouldKeepOwnedChallengesAndAdmitAnUnownedOneForSignInOnly() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "passkey_sign_in_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(
                database, "SET session_replication_role = 'replica'; " + insert("VERIFY", "7"));

        migrate(database, liquibase -> PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG));

        PracticeMigrationFixture.execute(database, insert("SIGN_IN", "NULL"));
        assertThat(PracticeMigrationFixture.column(database, ROWS)).containsExactly("SIGN_IN:-", "VERIFY:7");
        assertRefused(database, insert("REGISTER", "NULL"));
        assertRefused(database, "SET session_replication_role = 'replica'; " + insert("SIGN_IN", "7"));

        migrate(database, liquibase -> PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG));

        assertThat(PracticeMigrationFixture.column(database, ROWS)).containsExactly("VERIFY:7");
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(database, insert("SIGN_IN", "NULL")))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("account_id");
    }

    private static void assertRefused(TestDatabase database, String sql) {
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(database, sql))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_passkey_challenge_account");
    }

    private static String insert(String purpose, String account) {
        return """
                INSERT INTO passkey_challenge (id, account_id, token_id, purpose, options_json, expires_at)
                VALUES (gen_random_uuid(), %s, gen_random_uuid(), '%s', '{}', now())""".formatted(account, purpose);
    }

    private interface Step {
        void on(Liquibase liquibase) throws LiquibaseException;
    }

    private static void migrate(TestDatabase database, Step step) throws Exception {
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            step.on(liquibase);
        }
    }
}
