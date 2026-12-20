package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * Every attempt that froze a route before the catalog column existed gets its catalog: the personal purse an instance
 * model, a workspace route a workspace model when the workspace has one with these ids on this connection, else an
 * instance model, also when another workspace has a model with these ids. An attempt that froze no route names none,
 * and a frozen route can no longer leave it out.
 */
@Tag("database")
class MentorRouteCatalogMigrationTest {
    private static final String CHANGELOG = "-fix-mentor-route-names-its-catalog.xml";
    private static final String CONTEXT = "prod";

    private static final String CATALOGS = """
            SELECT id::text || ' ' || coalesce(route_model_catalog, '-') FROM mentor_attempt
            WHERE request_id::text LIKE '%00000097982_' ORDER BY id
            """;

    private static final String ROWS = """
            INSERT INTO workspace(id, slug, display_name, account_login, account_type, status)
            VALUES (979800, 'mentor-route-catalog', 'Mentor route catalog', 'mentor-route-catalog', 'ORG', 'ACTIVE'),
                (979810, 'mentor-route-catalog-other', 'Other workspace', 'mentor-route-catalog-other', 'ORG',
                    'ACTIVE');
            INSERT INTO workspace_llm_connection(id, workspace_id, slug, display_name, base_url, api_protocol,
                created_at)
            VALUES (979801, 979800, 'scripted', 'Scripted', 'https://model.invalid/v1', 'openai-completions', now()),
                (979811, 979810, 'scripted', 'Scripted', 'https://model.invalid/v1', 'openai-completions', now());
            INSERT INTO workspace_llm_model(id, workspace_id, connection_id, slug, display_name, upstream_model_id,
                created_at)
            VALUES (979802, 979800, 979801, 'scripted', 'Scripted', 'scripted-model', now()),
                (979812, 979810, 979811, 'scripted', 'Scripted', 'scripted-model', now());
            INSERT INTO item(id, workspace_id, kind, source_id, created_at)
            VALUES (979800, 979800, 'test.item', 979800, now());
            INSERT INTO review(id, workspace_id, item_id, kind, item_version, origin, ordered_at, version_kind,
                audience)
            SELECT ('00000000-0000-0000-0000-00000097981' || n)::uuid, 979800, 979800, 'ITEM', 'test:' || n,
                'REQUEST', now(), 'ITEM_REVISION', 'PERSONAL'
            FROM generate_series(1, 5) n;
            INSERT INTO mentor_request(id, account_id, kind, event_id, review_id, workspace_id, version, state,
                opened_at, deadline, owner_kind)
            SELECT ('00000000-0000-0000-0000-00000097982' || n)::uuid, 1, 'REVIEW', gen_random_uuid(),
                ('00000000-0000-0000-0000-00000097981' || n)::uuid, 979800, 1, 'OPEN', now(), now(), 'PERSONAL'
            FROM generate_series(1, 5) n;
            INSERT INTO mentor_attempt(id, account_id, request_id, request_version, work_class, state, claims,
                lease_epoch, due_at, deadline, created_at, owner_kind)
            SELECT ('00000000-0000-0000-0000-00000097983' || n)::uuid, 1,
                ('00000000-0000-0000-0000-00000097982' || n)::uuid, 1, 'BACKGROUND', 'QUEUED', 0, 0, now(), now(),
                now(), 'PERSONAL'
            FROM generate_series(1, 5) n;
            UPDATE mentor_attempt SET route_payer = 'PERSONAL_PURSE', route_model_id = 979802,
                route_connection_id = 979801, route_tier = 'CLOUD', route_price_id = 1,
                route_context_window_tokens = 32000, route_max_output_tokens = 2048
            WHERE id = '00000000-0000-0000-0000-000000979831';
            UPDATE mentor_attempt SET route_payer = 'WORKSPACE', route_workspace_id = 979800, route_model_id = 979802,
                route_connection_id = 979801
            WHERE id = '00000000-0000-0000-0000-000000979832';
            UPDATE mentor_attempt SET route_payer = 'WORKSPACE', route_workspace_id = 979800, route_model_id = 979802,
                route_connection_id = 979899
            WHERE id = '00000000-0000-0000-0000-000000979833';
            UPDATE mentor_attempt SET route_payer = 'WORKSPACE', route_workspace_id = 979800, route_model_id = 979812,
                route_connection_id = 979811
            WHERE id = '00000000-0000-0000-0000-000000979835';
            """;

    @Test
    void shouldNameTheCatalogOfEveryFrozenRouteAndRequireItAfterwards() throws Exception {
        var owner = database();
        PracticeMigrationFixture.upgradeBefore(owner, CONTEXT, CHANGELOG);
        PracticeMigrationFixture.execute(owner, ROWS);

        liquibase(owner, liquibase -> PracticeMigrationFixture.upgradeOnly(liquibase, CONTEXT, CHANGELOG));

        assertThat(PracticeMigrationFixture.column(owner, CATALOGS))
                .containsExactly(
                        "00000000-0000-0000-0000-000000979831 INSTANCE",
                        "00000000-0000-0000-0000-000000979832 WORKSPACE",
                        "00000000-0000-0000-0000-000000979833 INSTANCE",
                        "00000000-0000-0000-0000-000000979834 -",
                        "00000000-0000-0000-0000-000000979835 INSTANCE");
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(
                        owner,
                        "UPDATE mentor_attempt SET route_model_catalog = NULL"
                                + " WHERE id = '00000000-0000-0000-0000-000000979832'"))
                .as("a frozen route names its catalog")
                .hasStackTraceContaining("ck_mentor_attempt_route_model_catalog_set");
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(
                        owner,
                        "UPDATE mentor_attempt SET route_model_catalog = 'WORKSPACE'"
                                + " WHERE id = '00000000-0000-0000-0000-000000979831'"))
                .as("the personal purse pays only for an instance model")
                .hasStackTraceContaining("ck_mentor_attempt_route_purse_catalog");

        liquibase(owner, liquibase -> PracticeMigrationFixture.rollbackOnly(liquibase, CONTEXT, CHANGELOG));
        assertThat(PracticeMigrationFixture.column(
                        owner,
                        "SELECT count(*)::text FROM information_schema.columns"
                                + " WHERE table_name = 'mentor_attempt' AND column_name = 'route_model_catalog'"))
                .as("the rollback drops the column")
                .containsExactly("0");
    }

    private static TestDatabase database() {
        String name = "mentor_route_catalog_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        return PostgreSQLTestContainer.asOwner(database);
    }

    private interface LiquibaseStep {
        void run(Liquibase liquibase) throws Exception;
    }

    private static void liquibase(TestDatabase database, LiquibaseStep step) throws Exception {
        var source = new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password());
        try (var connection = source.getConnection();
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            step.run(liquibase);
        }
    }
}
