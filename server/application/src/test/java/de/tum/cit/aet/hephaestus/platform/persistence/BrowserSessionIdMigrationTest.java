package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.DriverManager;
import java.util.UUID;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("database")
class BrowserSessionIdMigrationTest {
    private static final String CHANGELOG = "20261203190042-fix-sessions-stable-id.xml";
    private static final long ACCOUNT = 997301;
    private static final long OTHER_ACCOUNT = 997302;

    @Test
    void shouldGiveEveryBrowserTokenTheOldestSurvivingTokenOfItsChainAndEveryNewTokenItsPredecessorsSession()
            throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "browser_session_id_migration_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(database, """
                INSERT INTO account(id,display_name) VALUES(%d,'Browser owner'),(%d,'Other account');
                """.formatted(ACCOUNT, OTHER_ACCOUNT));
        String signIn = token(database, ACCOUNT, null);
        String second = token(database, ACCOUNT, signIn);
        String third = token(database, ACCOUNT, second);
        // The cleanup already removed this chain's first token: its oldest surviving token names the session.
        String oldestSurviving = token(database, ACCOUNT, UUID.randomUUID().toString());
        String latest = token(database, ACCOUNT, oldestSurviving);
        // A link to another account's token never joins that session.
        String foreignLink = token(database, OTHER_ACCOUNT, signIn);

        migrate(database);

        assertThat(sessionOf(database, signIn)).isEqualTo(signIn);
        assertThat(sessionOf(database, second)).isEqualTo(signIn);
        assertThat(sessionOf(database, third)).isEqualTo(signIn);
        assertThat(sessionOf(database, oldestSurviving)).isEqualTo(oldestSurviving);
        assertThat(sessionOf(database, latest)).isEqualTo(oldestSurviving);
        assertThat(sessionOf(database, foreignLink)).isEqualTo(foreignLink);

        String successor = token(database, ACCOUNT, third);
        String newSignIn = token(database, ACCOUNT, null);
        assertThat(sessionOf(database, successor))
                .as("a token minted after the migration, by either release, stays in its predecessor's session")
                .isEqualTo(signIn);
        assertThat(sessionOf(database, newSignIn)).isEqualTo(newSignIn);
    }

    /** Inserts a browser token as the issuer writes it, without the session id that the database sets. */
    private static String token(TestDatabase database, long account, @Nullable String predecessor) {
        String jti = UUID.randomUUID().toString();
        PracticeMigrationFixture.execute(
                database, """
                INSERT INTO issued_jwt(jti,account_id,issued_at,expires_at,predecessor_jti)
                VALUES('%s',%d,now(),now() + interval '1 hour',%s);
                """.formatted(jti, account, predecessor == null ? "NULL" : "'" + predecessor + "'"));
        return jti;
    }

    private static @Nullable String sessionOf(TestDatabase database, String jti) {
        return PracticeMigrationFixture.column(
                        database, "SELECT browser_session_id::text FROM issued_jwt WHERE jti='" + jti + "'")
                .getFirst();
    }

    private static void migrate(TestDatabase database) throws Exception {
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/changelog/next/" + CHANGELOG,
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            liquibase.update(new Contexts("prod"), new LabelExpression());
        }
    }
}
