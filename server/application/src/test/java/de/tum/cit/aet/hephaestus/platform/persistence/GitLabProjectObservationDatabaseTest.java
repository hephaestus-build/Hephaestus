package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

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
                    INSERT INTO gitlab.project_access (connected_project_id, workspace_id, provider_id, reader_native_id)
                    SELECT m.id, m.workspace_id, m.provider_id, reader FROM gitlab.connected_project m, unnest(ARRAY[71, 72]) reader
                    WHERE m.workspace_id = ?
                    """, workspace));
        }

        inWorkspace(979601, () -> {
            assertThat(jdbc.queryForList("SELECT id FROM gitlab.connected_project", Long.class))
                    .containsExactly(979621L);
            assertThat(jdbc.update("UPDATE gitlab.connected_project SET chosen_to_act = true WHERE id = 979622"))
                    .isZero();
            assertThat(jdbc.queryForList("""
                    SELECT c.workspace_id FROM gitlab.project p
                    CROSS JOIN LATERAL gitlab.connections_of_project(p.provider_id, p.native_id) c
                    WHERE p.id = 979611 ORDER BY c.workspace_id
                    """, Long.class)).containsExactly(979601L, 979602L);
            assertThat(jdbc.queryForObject("""
                    SELECT gitlab.forget_project_readers(provider_id, ARRAY[native_id], ARRAY[71::bigint])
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
}
