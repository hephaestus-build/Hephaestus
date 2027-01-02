package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("database")
class GitHubRepositoryObservationDatabaseTest extends RepositoryObservationRules {
    GitHubRepositoryObservationDatabaseTest() {
        super(Tool.GITHUB);
    }

    @BeforeEach
    void storeTwoReadersInEachWorkspace() {
        resetState("CLOSED");
        jdbc.update("""
                INSERT INTO github.repository_access(connected_repository_id, workspace_id, server_id, reader_native_id)
                SELECT m.id, m.workspace_id, m.server_id, reader
                FROM github.connected_repository m, unnest(ARRAY[71, 72]) reader WHERE m.id IN (979621, 979622)
                """);
    }

    /** The row of a collaborator is removed once, by the sync of one workspace. */
    @Test
    void aRemovedCollaboratorLosesTheRepositoryInEveryWorkspace() {
        jdbc.execute("""
                INSERT INTO provider_user(id, provider_user_key, server_id, login, type)
                SELECT 979671, 71, server_id, 'collaborator', 'USER' FROM github.repository WHERE id = 979611
                ON CONFLICT DO NOTHING;
                INSERT INTO github.repository_collaborator(repository_id, user_id, permission)
                VALUES (979611, 979671, 'WRITE');
                """);

        inWorkspace(
                979601,
                () -> assertThat(app.update("DELETE FROM github.repository_collaborator WHERE user_id = 979671"))
                        .isOne());

        assertThat(readers()).containsExactly("979621 72", "979622 72");
    }

    @Test
    void aRepositoryThatMovesToAnotherOwnerLosesItsReadersInEveryWorkspace() {
        inWorkspace(
                979601,
                () -> assertThat(app.update(
                                "UPDATE github.repository SET name_with_owner = 'elsewhere/moved' WHERE id = 979611"))
                        .isOne());

        assertThat(readers()).isEmpty();
    }

    private List<String> readers() {
        return jdbc.query("""
                SELECT connected_repository_id, reader_native_id FROM github.repository_access
                WHERE connected_repository_id IN (979621, 979622) ORDER BY connected_repository_id, reader_native_id
                """, (row, number) -> row.getLong(1) + " " + row.getLong(2));
    }
}
