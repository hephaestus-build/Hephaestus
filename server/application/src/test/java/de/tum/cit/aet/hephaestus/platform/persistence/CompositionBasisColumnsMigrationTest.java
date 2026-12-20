package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.util.Objects;
import java.util.UUID;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** A composition basis moves its staged captures and its tool trace out of its payload into columns of their own. */
@Tag("database")
class CompositionBasisColumnsMigrationTest {
    private static final String CHANGELOG = "-fix-composition-trace-columns.xml";
    private static final String CONVERSION = "'1796282020116-2'";

    /**
     * The conversion seed runs on each release an upgrade can start from: the 1.0 baseline (v1.0.0-rc.1), a later release
     * before this change set, and a release that already has it.
     */
    @ParameterizedTest
    @ValueSource(strings = {"baseline", "before", "after"})
    void shouldMoveTheCopiesAndTheTraceOfABasisIntoTheirColumnsUnchanged(String release) throws Exception {
        String name = "composition_columns_seed_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        switch (release) {
            case "baseline" -> {
                try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                        var liquibase = new Liquibase(
                                "db/master.xml",
                                new ClassLoaderResourceAccessor(),
                                DatabaseFactory.getInstance()
                                        .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
                    liquibase.update("1.0.0-baseline", new Contexts("prod"), new LabelExpression());
                }
            }
            case "before" -> PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
            default -> PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        }
        // The seed turns the foreign keys off, which only a superuser may do.
        PracticeMigrationFixture.execute(superuser(owner), seed("composition-basis-columns.seed.sql"));

        PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        // A second run of the conversion, as after a run that stopped before Liquibase recorded it, changes nothing.
        PracticeMigrationFixture.execute(owner, "DELETE FROM databasechangelog WHERE id IN (" + CONVERSION + ")");
        PostgreSQLTestContainer.migrateDatabase(owner, "prod");

        PracticeMigrationFixture.execute(owner, seed("composition-basis-columns.expect.sql"));
    }

    /** A rollback puts the staged captures and the trace back into the payload, as the previous release reads them. */
    @Test
    void shouldPutTheCopiesAndTheTraceBackIntoThePayloadOnRollback() throws Exception {
        String name =
                "composition_columns_rollback_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(superuser(owner), seed("composition-basis-columns.seed.sql"));
        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
        }

        // Only a list that holds something goes back: the previous release keeps a basis whose payload has a trace.
        assertThat(payloadIs(owner, "979511", """
                        {"files": {"INDEX.json": "e30="},
                         "copies": [{"copyId": "00000000-0000-0000-0000-000000979522", "attempt": 1}],
                         "tools": [{"attempt": 1, "callId": "check", "tool": "check_package", "destination": "ON_WORK",
                                    "arguments": {"summary": "Grüße – a checked draft"}, "outcome": "checked",
                                    "draftId": "d1"}]}""")).isTrue();
        assertThat(payloadIs(owner, "979512", """
                        {"files": {"INDEX.json": "e30="}}""")).isTrue();
        assertThat(payloadIs(owner, "979513", """
                        {"files": {"INDEX.json": "e30="},
                         "copies": [{"copyId": "00000000-0000-0000-0000-000000979525", "attempt": 0}]}""")).isTrue();
        assertThat(payloadIs(owner, "979514", """
                        {"files": {"INDEX.json": "e30="}, "meta": {"kept": true},
                         "tools": [{"attempt": 2, "callId": "publish", "tool": "publish_package",
                                    "destination": "PRACTICE_PAGE", "published": true, "draftId": "d2", "cut": true}]}""")).isTrue();
        assertThat(PracticeMigrationFixture.column(
                        owner,
                        "SELECT count(*) FROM information_schema.columns WHERE table_name = 'review_composition_basis'"
                                + " AND column_name IN ('copies', 'tools')"))
                .containsExactly("0");
    }

    /** Whether the seeded basis that ends in {@code job} holds exactly {@code json} as its payload. */
    private static boolean payloadIs(TestDatabase database, String job, String json) {
        return "t"
                .equals(PracticeMigrationFixture.column(
                                database,
                                "SELECT payload = CAST('" + json.replace("'", "''") + "' AS jsonb)"
                                        + " FROM review_composition_basis"
                                        + " WHERE job_id = '00000000-0000-0000-0000-000000" + job + "'")
                        .getFirst());
    }

    /** The same database as {@code database}, as the container's superuser. */
    private static TestDatabase superuser(TestDatabase database) {
        var administrator = PostgreSQLTestContainer.administrator();
        return new TestDatabase(database.jdbcUrl(), administrator.username(), administrator.password());
    }

    private static String seed(String filename) throws Exception {
        try (var input = Objects.requireNonNull(
                CompositionBasisColumnsMigrationTest.class.getResourceAsStream("/db/cutover-seeds/" + filename))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
