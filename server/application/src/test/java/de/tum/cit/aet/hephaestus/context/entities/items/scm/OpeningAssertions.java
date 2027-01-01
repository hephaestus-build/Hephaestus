package de.tum.cit.aet.hephaestus.context.entities.items.scm;

import static org.assertj.core.api.Assertions.assertThat;

import org.springframework.jdbc.core.JdbcTemplate;

public record OpeningAssertions(JdbcTemplate jdbc, long workspace, String change, String issue) {
    public void assertOpenings(boolean pull, int count) {
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM item_event WHERE workspace_id = ? AND name = ?",
                        Long.class,
                        workspace,
                        (pull ? change : issue) + ".opened"))
                .isEqualTo((long) count);
    }

    public void assertReviewable(String name) {
        assertThat(jdbc.queryForObject("""
                SELECT stop_reason IS NULL AND (item_version IS NOT NULL OR pending_fence IS NOT NULL)
                FROM item_event WHERE workspace_id = ? AND name = ?
                """, Boolean.class, workspace, name)).isTrue();
    }

    public void assertLate() {
        assertThat(jdbc.queryForObject(
                        "SELECT stop_reason FROM item_event WHERE workspace_id = ? AND name = ?",
                        String.class,
                        workspace,
                        change + ".opened"))
                .isEqualTo("ARRIVED_LATE");
    }
}
