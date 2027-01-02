package de.tum.cit.aet.hephaestus.organizations.workspaces;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** The closed workspaces with and without an erasure date, as the database holds them. */
class ClosedWorkspaceErasureJobIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final Instant TIME = Instant.parse("2026-12-20T10:00:00Z");

    @Autowired
    private ClosedWorkspaceErasureJob job;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Test
    void shouldEraseOnlyTheClosedWorkspacesWhoseDateHasPassed() {
        long due = closed(TIME);
        long later = closed(TIME.plusSeconds(1));
        long undated = closed(null);

        job.eraseDue(TIME);

        assertThat(status(due)).isEqualTo("PURGED");
        assertThat(status(later)).isEqualTo("SUSPENDED");
        assertThat(status(undated)).isEqualTo("SUSPENDED");
    }

    private long closed(@Nullable Instant eraseAfter) {
        long id = workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace(
                        "closed-" + UUID.randomUUID().toString().substring(0, 8)))
                .getId();
        jdbc.update(
                "UPDATE workspace SET status = 'SUSPENDED', closing_at = ?, erase_after = ? WHERE id = ?",
                Timestamp.from(TIME.minusSeconds(60)),
                eraseAfter == null ? null : Timestamp.from(eraseAfter),
                id);
        return id;
    }

    private @Nullable String status(long workspace) {
        return jdbc.queryForObject("SELECT status FROM workspace WHERE id = ?", String.class, workspace);
    }
}
