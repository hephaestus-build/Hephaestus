package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.DriverManager;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** A GitLab group that was stored as a personal workspace becomes an organization and loses its erasure mark (#6184). */
@Tag("database")
class GitLabGroupAccountTypeMigrationTest {
    private static final String CHANGELOG = "-fix-gitlab-group-account-type.xml";

    @ParameterizedTest
    @ValueSource(strings = {"prod", "dev"})
    void shouldCorrectOnlyGitLabGroupsStoredAsPersonal(String context) throws Exception {
        String name = "gitlab_group_type_" + context;
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, context, CHANGELOG);
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO workspace(id,slug,display_name,account_login,account_type,status,
                                      namespace_erasure_pending_at,namespace_erased_at) VALUES
                  (979801,'type-group','G','type-group','USER','ACTIVE',now(),NULL),
                  (979802,'type-personal','P','type-personal','USER','ACTIVE',now(),NULL),
                  (979803,'type-both','B','type-both','USER','ACTIVE',now(),NULL),
                  (979804,'type-erased','E','type-erased','USER','PURGED',NULL,now()),
                  (979805,'type-org','O','type-org','ORG','ACTIVE',NULL,NULL),
                  (979806,'type-none','N','type-none','USER','ACTIVE',NULL,NULL),
                  (979807,'type-purged','U','type-purged','USER','PURGED',NULL,NULL);
                INSERT INTO connection(id,workspace_id,kind,instance_key,config) VALUES
                  (979811,979801,'GITLAB','a','{"type":"GITLAB","gitlabGroupId":1}'),
                  (979812,979802,'GITHUB','b','{"type":"GITHUB_PAT"}'),
                  (979813,979803,'GITLAB','c','{"type":"GITLAB","gitlabGroupId":3}'),
                  (979814,979803,'GITHUB','d','{"type":"GITHUB_PAT"}'),
                  (979815,979804,'GITLAB','e','{"type":"GITLAB","gitlabGroupId":4}'),
                  (979816,979805,'GITLAB','f','{"type":"GITLAB","gitlabGroupId":5}'),
                  (979817,979807,'GITLAB','g','{"type":"GITLAB","gitlabGroupId":7}');
                UPDATE connection SET state = 'UNINSTALLED' WHERE id = 979817;
                INSERT INTO workspace_namespace_erasure_connection(connection_id,workspace_id,created_at) VALUES
                  (979811,979801,now()),(979812,979802,now()),(979813,979803,now());
                """);

        // A stopped process can commit the correction before Liquibase records it, so the second run must change
        // nothing.
        for (int run = 1; run <= 2; run++) {
            try (var liquibase = liquibase(owner)) {
                PracticeMigrationFixture.upgradeOnly(liquibase, context, CHANGELOG);
                assertCorrected(owner);
                if (run == 2)
                    assertThatThrownBy(() -> PracticeMigrationFixture.rollbackOnly(liquibase, context, CHANGELOG))
                            .hasMessageContaining("restore the verified pre-upgrade database backup");
            }
            if (run == 1)
                PracticeMigrationFixture.execute(owner, "DELETE FROM databasechangelog WHERE id = '1797710400000-1'");
        }
    }

    private static void assertCorrected(TestDatabase owner) {
        assertThat(PracticeMigrationFixture.column(
                        owner,
                        "SELECT slug || ' ' || account_type || ' ' || (namespace_erasure_pending_at IS NOT NULL)::text"
                                + " FROM workspace WHERE id BETWEEN 979801 AND 979807 ORDER BY id"))
                .containsExactly(
                        "type-group ORG false",
                        "type-personal USER true",
                        "type-both USER true",
                        "type-erased USER false",
                        "type-org ORG false",
                        "type-none USER false",
                        "type-purged ORG false");
        assertThat(PracticeMigrationFixture.column(
                        owner,
                        "SELECT workspace_id::text FROM workspace_namespace_erasure_connection"
                                + " WHERE workspace_id BETWEEN 979801 AND 979807 ORDER BY 1"))
                .containsExactly("979802", "979803");
    }

    private static Liquibase liquibase(TestDatabase owner) throws Exception {
        var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
        return new Liquibase(
                "db/master.xml",
                new ClassLoaderResourceAccessor(),
                DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(connection)));
    }
}
