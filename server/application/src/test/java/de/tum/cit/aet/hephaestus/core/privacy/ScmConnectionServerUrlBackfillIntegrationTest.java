package de.tum.cit.aet.hephaestus.core.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import liquibase.database.core.PostgresDatabase;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.CustomChangeException;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** Runs on the schema that the change set meets in an upgrade, where the config still holds the server URL. */
@Tag("integration")
class ScmConnectionServerUrlBackfillIntegrationTest {
    private static final String CONFIGURED = "https://gitlab.corp.example";

    @Test
    void shouldRefuseAConfiguredPathBeforeWritingAnyConnection() throws Exception {
        var source = beforeTheBackfill("scm_connection_server_path");
        var jdbc = new JdbcTemplate(source);
        addWithoutUrl(jdbc);

        assertThatThrownBy(() -> backfill(source, new ScmConnectionServerUrlBackfillChange(CONFIGURED + "/other/")))
                .isInstanceOf(CustomChangeException.class)
                .hasMessageContaining("without a path");
        assertThat(urlOf(jdbc, 1)).isNull();
    }

    @Test
    void shouldStopBeforeARootProviderCouldRelayAnErasureBetweenTwoStoredPaths() throws Exception {
        var source = beforeTheBackfill("scm_connection_legacy_paths");
        var jdbc = new JdbcTemplate(source);
        addWithoutUrl(jdbc);
        jdbc.update("""
                INSERT INTO identity_provider(type,server_url,created_at)
                VALUES ('GITLAB','HTTPS://GITLAB.CORP.EXAMPLE:443/a',now()), ('GITLAB',?,now())
                """, CONFIGURED + "/b");

        assertThatThrownBy(() -> backfill(source, new ScmConnectionServerUrlBackfillChange(CONFIGURED + "/")))
                .isInstanceOf(CustomChangeException.class)
                .hasMessageContaining("stored GitLab");
        assertThat(urlOf(jdbc, 1)).isNull();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM identity_provider WHERE type='GITLAB' AND server_url=?",
                        Long.class,
                        CONFIGURED))
                .isZero();
    }

    @Test
    void shouldUseTheLoginAddressWhenTheDefaultIsBlank() throws Exception {
        var source = beforeTheBackfill("scm_connection_login_address");
        var jdbc = new JdbcTemplate(source);
        addWithoutUrl(jdbc);

        backfill(source, new ScmConnectionServerUrlBackfillChange(" ", CONFIGURED + "/"));

        assertThat(urlOf(jdbc, 1)).isEqualTo(CONFIGURED);
    }

    @Test
    void shouldStoreTheInstanceThatEachConnectionAlreadyUsedAndRegisterIt() throws Exception {
        var source = beforeTheBackfill("scm_connection_server_url");
        var jdbc = new JdbcTemplate(source);
        addWithoutUrl(jdbc);
        jdbc.execute("""
                INSERT INTO workspace(id, slug, display_name, account_login, account_type, status) VALUES
                    (2, 'backfill-2', 'Backfill', 'backfill-2', 'ORG', 'ACTIVE'),
                    (3, 'backfill-3', 'Backfill', 'backfill-3', 'ORG', 'ACTIVE');
                INSERT INTO connection(id, workspace_id, kind, instance_key, state, config) VALUES
                    (2, 2, 'GITHUB', 'github', 'ACTIVE', '{"type":"GITHUB_PAT","serverUrl":" "}'),
                    (3, 3, 'GITLAB', 'stated', 'ACTIVE',
                        '{"type":"GITLAB","serverUrl":"https://gitlab.other.example","gitlabGroupId":2}'),
                    (4, 1, 'OUTLINE', 'outline', 'PENDING', '{"type":"OUTLINE"}');
                """);

        backfill(source, new ScmConnectionServerUrlBackfillChange(CONFIGURED + "/"));
        backfill(source, new ScmConnectionServerUrlBackfillChange(CONFIGURED + "/"));

        assertThat(urlOf(jdbc, 1)).isEqualTo(CONFIGURED);
        assertThat(urlOf(jdbc, 2)).isEqualTo("https://github.com");
        assertThat(urlOf(jdbc, 3)).isEqualTo("https://gitlab.other.example");
        assertThat(urlOf(jdbc, 4)).isNull();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM identity_provider WHERE type = 'GITLAB' AND server_url = ?",
                        Long.class,
                        CONFIGURED))
                .isEqualTo(1L);
    }

    private static DriverManagerDataSource beforeTheBackfill(String database) throws Exception {
        var created = PostgreSQLTestContainer.createDatabase(database);
        PracticeMigrationFixture.upgradeBefore(created, "prod", "20261103164932-fix-scm-connection-server-url.xml");
        return new DriverManagerDataSource(created.jdbcUrl(), created.username(), created.password());
    }

    /** Workspace 1 and its GitLab connection 1, which states no server. */
    private static void addWithoutUrl(JdbcTemplate jdbc) {
        jdbc.execute("""
                INSERT INTO workspace(id, slug, display_name, account_login, account_type, status)
                VALUES (1, 'backfill', 'Backfill', 'backfill', 'ORG', 'ACTIVE');
                INSERT INTO connection(id, workspace_id, kind, instance_key, state, config)
                VALUES (1, 1, 'GITLAB', 'gitlab', 'ACTIVE', '{"type":"GITLAB","gitlabGroupId":1}');
                """);
    }

    private static void backfill(DriverManagerDataSource source, ScmConnectionServerUrlBackfillChange change)
            throws Exception {
        try (var connection = source.getConnection()) {
            var database = new PostgresDatabase();
            database.setConnection(new JdbcConnection(connection));
            change.execute(database);
            // Liquibase turns autocommit off, and it commits a change set itself.
            connection.commit();
        }
    }

    private static @Nullable String urlOf(JdbcTemplate jdbc, long id) {
        return jdbc.queryForObject("SELECT config ->> 'serverUrl' FROM connection WHERE id = ?", String.class, id);
    }

    @Test
    void shouldGiveEverySourceControlConfigOneInstance() {
        assertThat(new GitHubPatConfig(null).serverUrl()).isEqualTo("https://github.com");
        assertThat(new GitHubAppConfig(1L, null).serverUrl()).isEqualTo("https://github.com");
        assertThatThrownBy(() -> new GitLabConfig(" ", 1L, null)).isInstanceOf(IllegalArgumentException.class);
    }
}
