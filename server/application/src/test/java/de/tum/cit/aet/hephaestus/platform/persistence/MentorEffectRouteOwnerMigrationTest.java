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

/**
 * #6042: every mentor effect names the person who asked, as its account and as its route's linked account. The check
 * replaces the one that let a team's effect have no account. It applies, validated, to the table that no released
 * version writes; its rollback restores the old check; and it applies again.
 */
@Tag("database")
class MentorEffectRouteOwnerMigrationTest {
    private static final String CHANGELOG = "-fix-mentor-effect-route-owner.xml";
    private static final String CHECKS = "SELECT conname || ':' || convalidated FROM pg_constraint"
            + " WHERE conrelid = 'public.mentor_effect'::regclass"
            + " AND conname IN ('ck_mentor_effect_route_owner', 'ck_mentor_effect_owner') ORDER BY conname";

    @Test
    void shouldReplaceTheOwnerCheckWithTheRouteOwnerCheckAndRollBack() throws Exception {
        String name =
                "mentor_effect_route_owner_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        assertThat(PracticeMigrationFixture.column(owner, CHECKS)).containsExactly("ck_mentor_effect_owner:true");

        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
            assertThat(PracticeMigrationFixture.column(owner, CHECKS))
                    .as("applied and validated")
                    .containsExactly("ck_mentor_effect_route_owner:true");

            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
            assertThat(PracticeMigrationFixture.column(owner, CHECKS))
                    .as("the rollback restores the old check")
                    .containsExactly("ck_mentor_effect_owner:true");

            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
            assertThat(PracticeMigrationFixture.column(owner, CHECKS))
                    .as("applied again")
                    .containsExactly("ck_mentor_effect_route_owner:true");
        }
    }
}
