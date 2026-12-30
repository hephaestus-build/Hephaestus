package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.util.Objects;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("database")
class OneVersionOfDeliveryMigrationTest {

    @Test
    void shouldCheckAStoredActionThatVariantAdmissionSkipped() throws Exception {
        String changelog = "-refactor-delivery-from-one-release.xml";
        String name = "one_delivery_version_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, "prod", changelog);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        try (var seed =
                Objects.requireNonNull(getClass().getResourceAsStream("/db/cutover-seeds/wanted-and-seen.seed.sql"))) {
            PracticeMigrationFixture.execute(database, new String(seed.readAllBytes(), StandardCharsets.UTF_8));
        }
        PracticeMigrationFixture.execute(database, """
                UPDATE agent_action SET restore_barrier_at = now(), restore_outcome = 'NOT_DECODED'
                WHERE workspace_id=983100 AND state='ADMITTED'
                  AND (kind='SLACK_NOTICE' OR operation='RETRACT'
                       OR (kind='SLACK_POST' AND wanted='GONE'));
                INSERT INTO agent_action (id,workspace_id,kind,lane_key,idempotency_key,delivery_key,
                    state,payload,attempts,max_attempts,lease_epoch,leased_until,next_attempt_at,created_at,updated_at,
                    wanted,seen,restore_barrier_at,restore_outcome)
                VALUES (gen_random_uuid(),983100,'SLACK_NOTICE','not-sent','not-sent','v0:not-sent',
                    'EXECUTING','{}',1,3,1,now()+interval '1 minute',now(),now(),now(),
                    'NOT_SENT','NOTHING',now(),'NOT_DECODED'),
                       (gen_random_uuid(),983100,'SLACK_POST','remove-reply','remove-reply','v0:remove-reply',
                    'ADMITTED','{}',0,3,0,NULL,now(),now(),now(),'GONE','NOTHING',now(),'NOT_DECODED');
                """);
        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", changelog);
        }

        assertThat(PracticeMigrationFixture.column(database, """
                SELECT DISTINCT kind||' '||COALESCE(operation,'-')||' '||wanted||' '||restore_outcome||' '||(check_after IS NOT NULL)
                FROM agent_action
                WHERE workspace_id=983100 AND restore_barrier_at IS NOT NULL
                ORDER BY 1
                """))
                .containsExactly(
                        "SLACK_NOTICE - NOT_SENT NOT_DECODED false",
                        "SLACK_NOTICE - PRESENT PENDING true",
                        "SLACK_POST - GONE REPEATS false",
                        "WORK_COMMENT RETRACT PRESENT REPEATS false");
    }
}
