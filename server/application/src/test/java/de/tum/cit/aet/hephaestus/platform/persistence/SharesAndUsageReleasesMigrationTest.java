package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.DriverManager;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Support shares and the stored half-years of Hephaestus in numbers go. An unfinished erasure continues without them. */
@Tag("database")
class SharesAndUsageReleasesMigrationTest {
    private static final String CHANGELOG = "-refactor-remove-shares-and-usage-releases.xml";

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
            VALUES (1, TRUE, '["2025-04"]', 7);
            INSERT INTO person_data_request(id, state, created_at, expires_at, version, selections_json, counts_json,
                completed_json)
            SELECT gen_random_uuid(), state, now(), now() + interval '1 day', 0, selections,
                '{"support_share":1,"support_share_received":0,"result":3}', '{"support_share":{"count":1}}'
            FROM (VALUES ('ERASING', '{"support_share":{"rows":[]},"support_share_received":{"rows":[]},"result":{"rows":[]}}'),
                ('FAILED', NULL), ('COMPLETE', NULL)) request(state, selections);""";

    @Test
    void shouldDropTheTablesKeepTheSwitchAndLetAnErasureContinue() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "shares_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(database, EARLIER_ROWS);

        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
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
        assertThat(PracticeMigrationFixture.column(
                        database,
                        "SELECT concat_ws('|', state, selections_json, counts_json, completed_json)"
                                + " FROM person_data_request ORDER BY state"))
                .containsExactly(
                        "COMPLETE|{\"support_share\":1,\"support_share_received\":0,\"result\":3}|{\"support_share\":{\"count\":1}}",
                        "ERASING|{\"result\": {\"rows\": []}}|{\"result\": 3}|{}",
                        "FAILED|{\"result\": 3}|{}");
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
