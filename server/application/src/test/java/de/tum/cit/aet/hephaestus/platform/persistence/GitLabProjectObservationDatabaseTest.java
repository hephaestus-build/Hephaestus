package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("database")
class GitLabProjectObservationDatabaseTest extends RepositoryObservationRules {
    GitLabProjectObservationDatabaseTest() {
        super(Tool.GITLAB);
    }

    /** A person who left a project loses it in every workspace, also when one workspace is bound. */
    @Test
    void aBoundTransactionForgetsAReaderInEveryWorkspaceAndSeesOnlyItsOwnConnection() {
        resetState("CLOSED");
        for (long workspace : new long[] {979601, 979602}) {
            inWorkspace(workspace, () -> jdbc.update("""
                    INSERT INTO gitlab.project_access (connected_project_id, workspace_id, server_id, reader_native_id)
                    SELECT m.id, m.workspace_id, m.server_id, reader FROM gitlab.connected_project m, unnest(ARRAY[71, 72]) reader
                    WHERE m.workspace_id = ?
                    """, workspace));
        }

        inWorkspace(979601, () -> {
            assertThat(jdbc.queryForList("SELECT id FROM gitlab.connected_project", Long.class))
                    .containsExactly(979621L);
            assertThat(
                            jdbc.update(
                                    "UPDATE gitlab.connected_project SET generated_paths = ARRAY['generated/'] WHERE id = 979622"))
                    .isZero();
            assertThat(jdbc.queryForList("""
                    SELECT c.workspace_id FROM gitlab.project p
                    CROSS JOIN LATERAL gitlab.connections_of_project(p.server_id, p.native_id) c
                    WHERE p.id = 979611 ORDER BY c.workspace_id
                    """, Long.class)).containsExactly(979601L, 979602L);
            assertThat(jdbc.queryForObject("""
                    SELECT gitlab.forget_project_readers(server_id, ARRAY[native_id], ARRAY[71::bigint])
                    FROM gitlab.project WHERE id = 979611
                    """, Integer.class)).isEqualTo(2);
        });

        for (long workspace : new long[] {979601, 979602}) {
            inWorkspace(
                    workspace,
                    () -> assertThat(
                                    jdbc.queryForList("SELECT reader_native_id FROM gitlab.project_access", Long.class))
                            .containsExactly(72L));
        }
    }

    /** The row of a member is removed once, by the sync of one workspace. */
    @Test
    void aRemovedMemberLosesOnlyThatProjectInEveryWorkspace() {
        resetState("CLOSED");
        jdbc.execute("""
                INSERT INTO gitlab.project(id, server_id, native_id, name, path_with_namespace, web_url, archived, visibility,
                    metadata_observed_at, default_branch)
                SELECT 979612, server_id, 979620, 'other', 'test/other', 'https://gitlab.com/test/other', false, 'PRIVATE',
                    '2020-01-01', 'main' FROM gitlab.project WHERE id = 979611;
                INSERT INTO gitlab.connected_project(id, workspace_id, connection_id, server_id, generated_paths, path_with_namespace, native_id)
                SELECT id + 10, workspace_id, connection_id, server_id, '{}', 'test/other', 979620 FROM gitlab.connected_project
                WHERE id IN (979621, 979622);
                INSERT INTO provider_user(id, provider_user_key, server_id, login, type)
                SELECT 979671, 71, server_id, 'member', 'USER' FROM gitlab.project WHERE id = 979611;
                INSERT INTO gitlab.project_member(project_id, user_id, origin, access_level)
                VALUES (979611, 979671, 'DIRECT', 'DEVELOPER'), (979612, 979671, 'DIRECT', 'DEVELOPER');
                """);
        for (long workspace : new long[] {979601, 979602}) {
            inWorkspace(workspace, () -> jdbc.update("""
                    INSERT INTO gitlab.project_access(connected_project_id, workspace_id, server_id, reader_native_id)
                    SELECT m.id, m.workspace_id, m.server_id, reader FROM gitlab.connected_project m, unnest(ARRAY[71, 72]) reader
                    WHERE m.workspace_id = ?
                    """, workspace));
        }
        var before = proofGenerations();

        inWorkspace(979601, () -> {
            assertThat(jdbc.queryForList("SELECT DISTINCT workspace_id FROM gitlab.project_access", Long.class))
                    .containsExactly(979601L);
            assertThat(jdbc.update("DELETE FROM gitlab.project_access WHERE workspace_id = 979602"))
                    .isZero();
            assertThat(jdbc.update("DELETE FROM gitlab.project_member WHERE project_id = 979611 AND user_id = 979671"))
                    .isOne();
        });

        assertThat(readers(979601)).containsExactly("979621 72", "979631 71", "979631 72");
        assertThat(readers(979602)).containsExactly("979622 72", "979632 71", "979632 72");
        assertThat(proofGenerations())
                .containsExactly(before.get(0) + 1, before.get(1) + 1, before.get(2), before.get(3));
    }

    /** A project has no connection of its own. Its move must still end what was read in every workspace. */
    @Test
    void aProjectThatMovesToAnotherGroupLosesItsReadersInEveryWorkspace() {
        resetState("CLOSED");
        for (long workspace : new long[] {979601, 979602}) {
            inWorkspace(workspace, () -> jdbc.update("""
                    INSERT INTO gitlab.project_access(connected_project_id, workspace_id, server_id, reader_native_id)
                    SELECT m.id, m.workspace_id, m.server_id, 71 FROM gitlab.connected_project m WHERE m.workspace_id = ?
                    """, workspace));
        }

        inWorkspace(
                979601,
                () -> assertThat(jdbc.update(
                                "UPDATE gitlab.project SET path_with_namespace = 'elsewhere/moved' WHERE id = 979611"))
                        .isOne());

        assertThat(readers(979601)).isEmpty();
        assertThat(readers(979602)).isEmpty();
    }

    private List<String> readers(long workspace) {
        var readers = new ArrayList<String>();
        inWorkspace(
                workspace,
                () -> readers.addAll(jdbc.query("""
                        SELECT connected_project_id, reader_native_id FROM gitlab.project_access
                        ORDER BY connected_project_id, reader_native_id
                        """, (row, number) -> row.getLong(1) + " " + row.getLong(2))));
        return readers;
    }

    private List<Long> proofGenerations() {
        return jdbc.query(
                "SELECT proof_generation FROM gitlab.connected_project WHERE id BETWEEN 979621 AND 979632 ORDER BY id",
                (row, number) -> row.getLong(1));
    }
}
