package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.DriverManager;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("database")
class RepositoryReaderAttentionMigrationTest {
    private static final String CHANGELOG = "-fix-reader-proof-connection-attention.xml";

    @Test
    void shouldFailExistingProofsWithoutAProviderCallAndRollBackWithoutRestoringAccess() throws Exception {
        String name = "reader_attention_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO workspace(id, slug, display_name, account_login, account_type, status)
                VALUES (971501, 'blocked', 'Blocked', 'blocked', 'ORG', 'ACTIVE'),
                       (971502, 'working', 'Working', 'working', 'ORG', 'ACTIVE');
                INSERT INTO connection(id, workspace_id, kind, instance_key, state, config, attention_problem)
                VALUES (971501, 971501, 'GITLAB', '971501', 'ACTIVE',
                        '{"type":"GITLAB","serverUrl":"https://gitlab.com","gitlabGroupId":971501}', 'CREDENTIAL_REVOKED'),
                       (971502, 971502, 'GITLAB', '971502', 'ACTIVE',
                        '{"type":"GITLAB","serverUrl":"https://gitlab.com","gitlabGroupId":971502}', 'WEBHOOK_UNAVAILABLE');
                INSERT INTO repository_to_monitor(id, workspace_id, generated_paths, name_with_owner, native_id,
                                                  proof_generation, unavailable_since, unavailable_retry_at)
                VALUES (971511, 971501, '[]', 'group/project', 42, 7, now() - interval '3 days', now() + interval '1 day'),
                       (971512, 971502, '[]', 'group/project', 42, 7, NULL, NULL);
                """);
        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
            assertThat(PracticeMigrationFixture.column(owner, """
                    SELECT visibility_class || ' ' || proof_state || ' ' || proof_reason || ' ' || proof_generation
                        || ' ' || coalesce(unavailable_retry_at > now(), false)::text
                    FROM repository_to_monitor WHERE id IN (971511, 971512) ORDER BY id
                    """))
                    .containsExactly(
                            "UNPROVEN FAILED CREDENTIAL_REVOKED 8 true", "UNPROVEN PENDING AWAITING_READERS 7 false");
        }

        // A stopped process can commit the backfill before Liquibase records its history row.
        PracticeMigrationFixture.execute(owner, "DELETE FROM databasechangelog WHERE id = '1797579305674-7'");
        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
            assertThatThrownBy(() -> PracticeMigrationFixture.execute(owner, """
                    UPDATE repository_to_monitor SET proof_state = 'PROVEN', visibility_class = 'WORKSPACE'
                    WHERE id = 971511
                    """))
                    .hasStackTraceContaining("ck_repository_to_monitor_readers_proof");

            PracticeMigrationFixture.execute(owner, """
                    INSERT INTO repository_to_monitor(id, workspace_id, generated_paths, name_with_owner, native_id)
                    VALUES (971513, 971501, '[]', 'group/new', 43),
                           (971514, 971502, '[]', 'group/new', 43);
                    """);
            assertThat(PracticeMigrationFixture.column(owner, """
                    SELECT proof_state || ' ' || proof_reason FROM repository_to_monitor
                    WHERE id IN (971513, 971514) ORDER BY id
                    """))
                    .containsExactly("FAILED CREDENTIAL_REVOKED", "PENDING AWAITING_READERS");

            PracticeMigrationFixture.execute(owner, """
                    UPDATE connection SET attention_problem = 'CREDENTIAL_REVOKED' WHERE id = 971501;
                    """);
            assertThat(PracticeMigrationFixture.column(owner, """
                    SELECT proof_reason || ' ' || proof_generation FROM repository_to_monitor
                    WHERE id IN (971511, 971513) ORDER BY id
                    """))
                    .containsExactly("CREDENTIAL_REVOKED 8", "CREDENTIAL_REVOKED 0");

            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
            assertThat(PracticeMigrationFixture.column(owner, """
                    SELECT visibility_class || ' ' || proof_state || ' ' || proof_reason || ' ' || proof_generation
                    FROM repository_to_monitor WHERE id IN (971511, 971513) ORDER BY id
                    """))
                    .containsExactly("UNPROVEN PENDING AWAITING_READERS 9", "UNPROVEN PENDING AWAITING_READERS 1");
        }
    }
}
