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

@Tag("database")
class OutlineCollectionProofMigrationTest {
    private static final String CHANGELOG = "-feat-outline-collection-proof.xml";
    private static final String PROOF = """
            SELECT concat_ws(' ', visibility_class, proof_state, proof_reason, proof_generation, version,
                CASE WHEN readers_synced_at IS NULL THEN 'undated' ELSE 'dated' END)
            FROM outline_collection WHERE workspace_id = 971761 AND collection_id = 'handbook'
            """;

    @Test
    void shouldWithdrawTeamAccessOnRollbackAndRequireANewAnswerAfterUpgrade() throws Exception {
        String name = "outline_proof_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO workspace(id, slug, display_name, account_login, account_type, status)
                VALUES (971761, 'handbook', 'Handbook', 'handbook', 'ORG', 'ACTIVE');
                INSERT INTO connection(id, workspace_id, kind, credentials_associated_data, state, config,
                                       server_url, origin, provider_team_id)
                VALUES (971762, 971761, 'OUTLINE', 'team-1', 'ACTIVE', '{"mode":"OUTLINE"}',
                        'https://docs.example', 'https://docs.example', 'team-1');
                INSERT INTO outline_collection(workspace_id, connection_id, collection_id, state, sync_status, updated_at)
                VALUES (971761, 971762, 'handbook', 'ENABLED', 'PENDING', now());
                """);
        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
            assertThat(PracticeMigrationFixture.column(owner, PROOF))
                    .containsExactly("UNPROVEN PENDING AWAITING_READERS 0 0 undated");
            PracticeMigrationFixture.execute(owner, """
                    UPDATE outline_collection SET visibility_class = 'PROVIDER_TEAM', proof_state = 'PROVEN',
                        proof_reason = 'OPEN_TO_TEAM', readers_synced_at = now(), proof_generation = 3, version = 7
                    WHERE workspace_id = 971761 AND collection_id = 'handbook'
                    """);
            assertThat(PracticeMigrationFixture.column(owner, PROOF))
                    .containsExactly("PROVIDER_TEAM PROVEN OPEN_TO_TEAM 3 7 dated");

            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
            var withdrawn = PracticeMigrationFixture.column(owner, PROOF);
            assertThat(withdrawn).containsExactly("UNPROVEN PENDING AWAITING_READERS 4 8 undated");

            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
            assertThat(PracticeMigrationFixture.column(owner, PROOF)).isEqualTo(withdrawn);
        }
    }
}
