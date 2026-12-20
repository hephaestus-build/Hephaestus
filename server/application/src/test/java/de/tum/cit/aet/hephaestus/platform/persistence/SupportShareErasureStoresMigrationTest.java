package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.DriverManager;
import java.util.UUID;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.LiquibaseException;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The upgrade deletes a support share whose sharer or recipient is an erased account (#5364): a purge of a release
 * before support shares left it, and no erasure runs for that account again. A share between two active accounts stays.
 * The deletion cannot be rolled back.
 */
@Tag("database")
class SupportShareErasureStoresMigrationTest {

    private static final String CHANGELOG = "-feat-support-share-erasure-stores.xml";
    private static final String KEPT = "00000000-0000-0000-0000-000000978101";
    private static final String OF_ERASED_SHARER = "00000000-0000-0000-0000-000000978102";
    private static final String TO_ERASED_RECIPIENT = "00000000-0000-0000-0000-000000978103";
    private static final String SHARES = "SELECT id::text FROM support_share WHERE id IN ('" + KEPT + "','"
            + OF_ERASED_SHARER + "','" + TO_ERASED_RECIPIENT + "') ORDER BY id";

    @Test
    void shouldDeleteTheSharesOfAnErasedAccountAndKeepTheOthers() throws Exception {
        String name = "support_share_orphans_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(owner, """
            INSERT INTO workspace(id,slug,display_name,account_login,account_type,status)
            VALUES(978100,'share-orphans','Share orphans','share-orphans','ORG','ACTIVE');
            INSERT INTO account(id,display_name,status) VALUES
              (978104,'Person','ACTIVE'),(978105,'Admin','ACTIVE'),(978106,'Erased','DELETED');
            INSERT INTO support_share(id,account_id,recipient_account_id,workspace_id,turn_id,created_at,expires_at)
            VALUES('00000000-0000-0000-0000-000000978101',978104,978105,978100,gen_random_uuid(),now(),now()+interval '7 days'),
                  ('00000000-0000-0000-0000-000000978102',978106,978105,978100,gen_random_uuid(),now(),now()+interval '7 days'),
                  ('00000000-0000-0000-0000-000000978103',978104,978106,978100,gen_random_uuid(),now(),now()+interval '7 days');
            """);
        assertThat(PracticeMigrationFixture.column(owner, SHARES))
                .containsExactly(KEPT, OF_ERASED_SHARER, TO_ERASED_RECIPIENT);

        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);

            assertThat(PracticeMigrationFixture.column(owner, SHARES))
                    .as("only the share between two active accounts stays")
                    .containsExactly(KEPT);
            assertThatThrownBy(() -> liquibase.rollback(1, new Contexts("prod"), new LabelExpression()))
                    .as("the deletion cannot be rolled back")
                    .isInstanceOf(LiquibaseException.class);
        }
    }
}
