package de.tum.cit.aet.hephaestus.platform.persistence;

import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeDatabase.column;
import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeDatabase.execute;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.NativeOrganization;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

@Tag("database")
@ExtendWith(TestDatabaseCleanup.class)
class PublishedViewsDatabaseTest {
    @Test
    void shouldOnlyReadRowsOfTheCallingOrganization() {
        var database = TestDatabaseCleanup.createMigratedDatabase("published_views");
        NativeOrganization.seedWork(database);
        var first = PostgreSQLTestContainer.asApplication(NativeOrganization.bind(database));
        var second = NativeOrganization.otherApplication(database);
        execute(second, """
                INSERT INTO workspace(id,slug,display_name,status)
                VALUES (978101,'other-results','Other results','ACTIVE')
                """);
        String items = "SELECT id FROM current_item";
        assertThat(column(first, items)).containsExactly("978006");
        assertThat(column(second, items)).isEmpty();
        assertReadOnly(first, "current_item");
    }

    private static void assertReadOnly(TestDatabase app, String view) {
        assertThat(column(app, """
                SELECT relname FROM pg_class WHERE relnamespace='public'::regnamespace
                  AND 'security_invoker=true'=ANY(reloptions)
                  AND NOT has_table_privilege(oid, 'INSERT,UPDATE,DELETE')
                  AND relname='%s'
                """.formatted(view))).containsExactly(view);
    }
}
