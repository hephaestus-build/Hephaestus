package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("database")
class WorkspaceSlugDestinationMigrationTest {
    private static final String CHANGELOG = "-refactor-remove-slug-destination.xml";

    @Test
    void shouldKeepBothPreviousAddressesAndTheTimeOfEachRename() throws Exception {
        String name = "slug_history_" + UUID.randomUUID().toString().replace("-", "");
        var database = TestDatabaseCleanup.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO workspace(id, slug, display_name, account_login, account_type, status)
                VALUES (981305, 'third', 'Third', 'third', 'ORG', 'ACTIVE');
                INSERT INTO workspace_slug_history(workspace_id, old_slug, new_slug, changed_at)
                VALUES (981305, 'first', 'second', '2026-01-01T00:00:00Z'),
                       (981305, 'second', 'third', '2026-01-02T00:00:00Z');
                """);

        PostgreSQLTestContainer.migrateDatabase(owner, "prod");

        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT h.old_slug FROM workspace_slug_history h JOIN workspace w ON w.id=h.workspace_id
                WHERE w.slug='third' AND (h.old_slug,h.changed_at) IN (
                    ('first', TIMESTAMPTZ '2026-01-01T00:00:00Z'), ('second', TIMESTAMPTZ '2026-01-02T00:00:00Z'))
                ORDER BY h.changed_at
                """)).containsExactly("first", "second");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT column_name FROM information_schema.columns WHERE table_schema='public'
                    AND table_name='workspace_slug_history' AND column_name='new_slug'
                """)).isEmpty();
    }
}
