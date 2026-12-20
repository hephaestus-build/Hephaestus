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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The stopped upgrade that replaces the team grant with a client session (ADR 0175 rule 11). It drops
 * {@code host_grant} and its store. An open erasure, which a {@code FAILED} one can stay for ever, loses the store's
 * selection, count and receipt and keeps every other store, so the new server, which no longer registers the store,
 * can continue it. Case table F5.
 */
@Tag("database")
class HostGrantRemovalMigrationTest {
    private static final String CHANGELOG = "-feat-host-client-session.xml";

    @ParameterizedTest
    @ValueSource(strings = {"prod", "dev"})
    void shouldRemoveOnlyTheHostGrantStoreFromAnOpenErasureAndDropTheTable(String context) throws Exception {
        var database = PostgreSQLTestContainer.createDatabase("host_grant_removal_" + context);
        PracticeMigrationFixture.upgradeBefore(database, context, CHANGELOG);
        String erasing = UUID.randomUUID().toString();
        String failed = UUID.randomUUID().toString();
        String preview = UUID.randomUUID().toString();
        PracticeMigrationFixture.execute(database, """
                INSERT INTO person_data_request(id,state,created_at,expires_at,version,selections_json,counts_json,
                    completed_json)
                VALUES('%1$s','ERASING',now(),now() + interval '1 day',0,
                    '{"host_grant":{"rows":[]},"host_pairing":{"rows":[]}}',
                    '{"host_grant":0,"host_pairing":2}',
                    '{"host_grant":{"count":0},"host_pairing":{"count":2}}'),
                      ('%2$s','FAILED',now(),now() + interval '1 day',0,
                    '{"host_grant":{"rows":[]}}','{"host_grant":0}','{}'),
                      ('%3$s','PREVIEW',now(),now() + interval '1 day',0,NULL,'{"host_pairing":3}','{}');
                """.formatted(erasing, failed, preview));

        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, context, CHANGELOG);
        }

        assertThat(PracticeMigrationFixture.column(database, "SELECT to_regclass('public.host_grant')::text"))
                .as("the team grant table is gone")
                .containsOnlyNulls();
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT state='ERASING'
                    AND selections_json::jsonb = '{"host_pairing":{"rows":[]}}'::jsonb
                    AND counts_json::jsonb = '{"host_pairing":2}'::jsonb
                    AND completed_json::jsonb = '{"host_pairing":{"count":2}}'::jsonb
                FROM person_data_request WHERE id='%s'
                """.formatted(erasing)))
                .as("the open erasure stays open and names only the stores that the server registers")
                .containsExactly("t");
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT state='FAILED' AND selections_json::jsonb = '{}'::jsonb AND counts_json::jsonb = '{}'::jsonb
                    AND completed_json::jsonb = '{}'::jsonb
                FROM person_data_request WHERE id='%s'
                """.formatted(failed)))
                .as("a failed erasure stays failed, so the operator can resume it")
                .containsExactly("t");
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT selections_json IS NULL AND counts_json='{"host_pairing":3}' AND completed_json='{}'
                FROM person_data_request WHERE id='%s'
                """.formatted(preview)))
                .as("a request without the store is not rewritten")
                .containsExactly("t");
    }
}
