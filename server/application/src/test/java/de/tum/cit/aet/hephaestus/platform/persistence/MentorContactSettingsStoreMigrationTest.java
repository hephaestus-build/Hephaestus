package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.DriverManager;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The rollback keeps every person's contact settings: it refuses while a row exists, and removes the store otherwise. */
@Tag("database")
class MentorContactSettingsStoreMigrationTest {
    private static final String CHANGELOG = "-feat-mentor-contact-settings-store.xml";
    private static final String CONTEXT = "prod";

    @Test
    void shouldRollBackOnlyWhileTheContactSettingsStoreIsEmpty() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase("mentor_contact_settings_store");
        PracticeMigrationFixture.upgradeBefore(database, CONTEXT, CHANGELOG);
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, CONTEXT, CHANGELOG);
            PracticeMigrationFixture.execute(database, """
                WITH owner AS (
                    INSERT INTO public.account (display_name, status) VALUES ('Contact owner', 'ACTIVE') RETURNING id
                )
                INSERT INTO public.mentor_contact_settings (account_id, initiative, preferred_route, paused, revision,
                    created_at, updated_at)
                SELECT id, 'OFTEN', NULL, NULL, 1, now(), now() FROM owner;
                """);

            assertThatThrownBy(() -> PracticeMigrationFixture.rollbackOnly(liquibase, CONTEXT, CHANGELOG))
                    .hasStackTraceContaining("Restore the verified pre-upgrade database backup");
            liquibase.getDatabase().rollback();
            assertThat(PracticeMigrationFixture.column(
                            database, "SELECT initiative FROM public.mentor_contact_settings"))
                    .containsExactly("OFTEN");

            PracticeMigrationFixture.execute(database, "DELETE FROM public.mentor_contact_settings");
            PracticeMigrationFixture.rollbackOnly(liquibase, CONTEXT, CHANGELOG);
            assertThat(PracticeMigrationFixture.column(
                            database, "SELECT to_regclass('public.mentor_contact_settings') IS NULL"))
                    .containsExactly("t");
        }
    }
}
