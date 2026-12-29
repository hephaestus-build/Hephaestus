package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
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
import org.springframework.core.io.ClassPathResource;

/** Support shares and the stored half-years of Hephaestus in numbers go. An unfinished erasure continues without them. */
@Tag("database")
class SharesAndUsageReleasesMigrationTest {
    private static final String CHANGELOG = "-refactor-remove-shares-and-usage-releases.xml";

    /**
     * The conversion seed runs on each release an upgrade can start from: the starting schema, a later release before this
     * change set, and a release that already has it.
     */
    @ParameterizedTest
    @ValueSource(strings = {"baseline", "before", "after"})
    void shouldRemoveOnlyTheSupportSharesFromTheUnfinishedErasures(String release) throws Exception {
        String name = "share_requests_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        switch (release) {
            case "baseline" -> {
                try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                        var liquibase = liquibase(connection)) {
                    liquibase.update("1.0.0-baseline", new Contexts("prod"), new LabelExpression());
                }
            }
            case "before" -> PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
            default -> PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        }
        PracticeMigrationFixture.execute(owner, seed(".seed.sql"));

        PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        PracticeMigrationFixture.execute(owner, seed(".expect.sql"));
        PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        PracticeMigrationFixture.execute(owner, seed(".expect.sql"));

        // The trigger is on again: a selection that really changes ends the export that the upgrade kept.
        PracticeMigrationFixture.execute(owner, SELECT_MORE_ROWS);
        assertThat(PracticeMigrationFixture.column(
                        owner, "SELECT id::text FROM account_export WHERE id = 986204 AND status = 'READY'"))
                .isEmpty();
    }

    private static final String SELECT_MORE_ROWS = """
            UPDATE person_data_request SET selections_json = jsonb_set(selections_json::jsonb,
                '{conversation_entry_tool_result_copy,rows}',
                '[{"columns":{"workspace_id":986201}},{"columns":{"workspace_id":986201}}]')::text
            WHERE id = '00000000-0000-0000-0000-000000986213'""";

    private static String seed(String suffix) throws Exception {
        return new ClassPathResource("db/cutover-seeds/support-share-erasures" + suffix)
                .getContentAsString(StandardCharsets.UTF_8);
    }

    private static Liquibase liquibase(Connection connection) throws Exception {
        return new Liquibase(
                "db/master.xml",
                new ClassLoaderResourceAccessor(),
                DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(connection)));
    }

    /** The replica role skips the foreign keys, so the share can name accounts that are not here. */
    private static final String EARLIER_ROWS = """
            SET session_replication_role = replica;
            INSERT INTO support_share(id, account_id, recipient_account_id, workspace_id, turn_id, created_at, expires_at)
            VALUES (gen_random_uuid(), 979902, 979903, 979901, gen_random_uuid(), now(), now() + interval '7 days');
            SET session_replication_role = origin;
            INSERT INTO usage_release(period_start, period_end, computed_at, schema_version, figures)
            VALUES ('2025-04-01', '2025-10-01', now(), 1, '{"status":"NOT_ENOUGH_ACTIVITY","figures":{}}');
            DELETE FROM public_usage_policy;
            INSERT INTO public_usage_policy(id, public_usage_allowed, public_usage_withdrawn, version)
            VALUES (1, TRUE, '["2025-04"]', 7);""";

    @Test
    void shouldDropTheTablesAndKeepTheSwitch() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "shares_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(database, EARLIER_ROWS);

        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = liquibase(connection)) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
        }

        assertThat(PracticeMigrationFixture.column(
                        database,
                        "SELECT coalesce(to_regclass('support_share')::text, to_regclass('usage_release')::text,"
                                + " to_regproc('guard_usage_release')::text)"))
                .containsOnlyNulls();
        assertThat(PracticeMigrationFixture.column(
                        database, "SELECT to_jsonb(p)::text FROM public_usage_policy p WHERE id = 1"))
                .containsExactly("{\"id\": 1, \"version\": 7, \"public_usage_allowed\": true}");
        assertThat(
                        PracticeMigrationFixture.column(
                                database,
                                "SELECT tgenabled::text FROM pg_trigger WHERE tgname = 'trg_person_data_request_reselected_exports'"))
                .containsExactly("O");
        assertThat(PracticeMigrationFixture.column(
                        database,
                        "SELECT column_name::text FROM information_schema.columns"
                                + " WHERE table_name = 'operator_statement' AND column_name = 'not_employer'"))
                .isEmpty();
    }
}
