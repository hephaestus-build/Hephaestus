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

/**
 * An earlier release stored a connection when a person started to connect. The upgrade deletes the ones that nobody
 * finished, and ends the ones that another record names, so the token that a provider can still hold stays known.
 */
@Tag("database")
class ConnectionPendingRemovalMigrationTest {
    private static final String CHANGELOG = "-refactor-remove-connection-pending.xml";
    private static final String STATES = "SELECT id || ' ' || state || ' ' || lifecycle_generation || ' '"
            + " || (credentials_encrypted IS NOT NULL) FROM connection WHERE id BETWEEN 978911 AND 978916 ORDER BY id";
    private static final String CAPTURED_REMOVALS =
            "SELECT id || ' ' || coalesce(provider_repair_capture_generation::text, 'none') FROM connection"
                    + " WHERE id IN (978918, 978919) ORDER BY id";
    private static final String CHECK_IS_VALID =
            "SELECT convalidated FROM pg_constraint WHERE conname = 'ck_connection_state'";

    @ParameterizedTest
    @ValueSource(strings = {"prod", "dev"})
    void shouldDeleteOnlyThePendingConnectionsThatNoRecordNamesAndEndTheOthers(String context) throws Exception {
        String name = "connection_pending_" + context;
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, context, CHANGELOG);
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO workspace(id,slug,display_name,account_login,account_type,status) VALUES
                  (978901,'pending-a','A','pending-a','ORG','ACTIVE'),
                  (978902,'pending-b','B','pending-b','ORG','ACTIVE');
                INSERT INTO connection(id,workspace_id,kind,instance_key,state,config) VALUES
                  (978911,978901,'GITHUB','a','ACTIVE','{"type":"GITHUB_PAT"}'),
                  (978912,978901,'SLACK',NULL,'PENDING','{"type":"SLACK"}'),
                  (978914,978902,'GITHUB',NULL,'PENDING','{"type":"GITHUB_PAT"}'),
                  (978915,978902,'SLACK','e','UNINSTALLED','{"type":"SLACK","teamId":"e"}'),
                  (978916,978902,'OUTLINE',NULL,'PENDING','{"type":"OUTLINE"}');
                INSERT INTO connection(id,workspace_id,kind,state,config,credentials_encrypted,credentials_alg,
                                       credentials_key_version)
                  VALUES (978913,978902,'SLACK','PENDING','{"type":"SLACK"}','x','AES-GCM',1);
                INSERT INTO connection(id,workspace_id,kind,instance_key,state,config,provider_teardown_requested_at,
                                       lifecycle_generation,credentials_generation,provider_repair_capture_generation)
                  VALUES (978918,978901,'OUTLINE','captured','UNINSTALLED','{"type":"OUTLINE"}',now(),2,5,5),
                         (978919,978901,'OUTLINE','not-captured','UNINSTALLED','{"type":"OUTLINE"}',now(),2,5,NULL);
                INSERT INTO connection_audit(connection_id,workspace_id,event_type,from_state,to_state,actor_kind)
                  VALUES (978911,978901,'INSTALL_BIND','PENDING','ACTIVE','SYSTEM'),
                         (978914,978902,'NOTE','PENDING','PENDING','ADMIN');
                INSERT INTO provider_resource_repair(id,identity_hash,kind,origin,resource_type,parent_id,resource_id,
                                                     state,created_at,updated_at,next_attempt_at,version,attempt_epoch,
                                                     removal_attempts)
                  VALUES ('00000000-0000-0000-0000-000000978921','pending-token','SLACK','https://slack.com',
                          'OAUTH_EXCHANGE','team','attempt','REGISTERING',now(),now(),now(),0,0,0);
                INSERT INTO connection_provider_repair(id,workspace_id,connection_id,repair_id,credentials_generation,
                                                       lifecycle_generation,connection_version)
                  VALUES ('00000000-0000-0000-0000-000000978922',978902,978913,
                          '00000000-0000-0000-0000-000000978921',0,0,0);
                INSERT INTO oauth_state_nonce(nonce,workspace_id,kind,issued_at,connection_id,lifecycle_generation)
                  VALUES ('unfinished',978901,'SLACK',now(),978912,0), ('reconnect',978901,'GITHUB',now(),978911,0);
                """);

        // A stopped process can commit a change set before Liquibase records it, so a second run must also pass.
        for (int run = 1; run <= 2; run++) {
            try (var liquibase = liquibase(owner)) {
                PracticeMigrationFixture.upgradeOnly(liquibase, context, CHANGELOG);
            }
            assertThat(PracticeMigrationFixture.column(owner, STATES))
                    .containsExactly(
                            "978911 ACTIVE 0 false",
                            "978913 UNINSTALLED 1 false",
                            "978914 UNINSTALLED 1 false",
                            "978915 UNINSTALLED 0 false");
            assertThat(PracticeMigrationFixture.column(owner, "SELECT connection_id FROM connection_provider_repair"))
                    .as("the token that Slack can still hold stays known")
                    .containsExactly("978913");
            assertThat(PracticeMigrationFixture.column(owner, "SELECT nonce FROM oauth_state_nonce"))
                    .containsExactly("reconnect");
            assertThat(PracticeMigrationFixture.column(
                            owner, "SELECT from_state FROM connection_audit WHERE connection_id = 978911"))
                    .as("the history keeps the old state")
                    .containsExactly("PENDING");
            assertThat(PracticeMigrationFixture.column(owner, CAPTURED_REMOVALS))
                    .as("a captured removal stays captured, and one that nobody captured stays so")
                    .containsExactly("978918 2", "978919 none");
            assertThat(PracticeMigrationFixture.column(owner, CHECK_IS_VALID)).containsExactly("t");
            assertThatThrownBy(() -> pending(owner)).hasStackTraceContaining("ck_connection_state");
            if (run == 1) {
                PracticeMigrationFixture.execute(
                        owner, "DELETE FROM databasechangelog WHERE filename LIKE '%" + CHANGELOG + "'");
            }
        }

        try (var liquibase = liquibase(owner)) {
            PracticeMigrationFixture.rollbackOnly(liquibase, context, CHANGELOG);
        }
        assertThat(PracticeMigrationFixture.column(owner, CHECK_IS_VALID)).containsExactly("t");
        assertThat(PracticeMigrationFixture.column(owner, CAPTURED_REMOVALS))
                .containsExactly("978918 5", "978919 none");
        pending(owner);
        assertThat(PracticeMigrationFixture.column(owner, "SELECT state FROM connection WHERE id = 978917"))
                .as("the previous release can start a request again")
                .containsExactly("PENDING");
    }

    private static void pending(TestDatabase owner) {
        PracticeMigrationFixture.execute(
                owner,
                "INSERT INTO connection(id,workspace_id,kind,state,config)"
                        + " VALUES (978917,978901,'OUTLINE','PENDING','{\"type\":\"OUTLINE\"}')");
    }

    private static Liquibase liquibase(TestDatabase owner) throws Exception {
        var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
        return new Liquibase(
                "db/master.xml",
                new ClassLoaderResourceAccessor(),
                DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(connection)));
    }
}
