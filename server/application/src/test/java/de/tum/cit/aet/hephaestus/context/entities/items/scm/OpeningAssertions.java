package de.tum.cit.aet.hephaestus.context.entities.items.scm;

import static org.assertj.core.api.Assertions.assertThat;

import org.springframework.jdbc.core.JdbcTemplate;

public record OpeningAssertions(JdbcTemplate jdbc, long workspace, String change, String issue) {
    public void assertOpenings(boolean pull, int count) {
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM item_event e JOIN item i ON i.id = e.item_id AND i.workspace_id = e.workspace_id"
                                + " WHERE e.workspace_id = ? AND i.kind = ? AND e.name = 'opened'",
                        Long.class,
                        workspace,
                        pull ? change : issue))
                .isEqualTo((long) count);
    }

    public void assertReviewable(String name) {
        assertThat(jdbc.queryForObject("""
                SELECT e.stop_reason IS NULL AND (e.item_version IS NOT NULL OR e.pending_fence IS NOT NULL)
                FROM item_event e JOIN item i ON i.id = e.item_id AND i.workspace_id = e.workspace_id
                WHERE e.workspace_id = ? AND i.kind = ? AND e.name = ?
                """, Boolean.class, workspace, change, name))
                .isTrue();
    }

    public void assertLate() {
        assertThat(jdbc.queryForObject(
                        "SELECT e.stop_reason FROM item_event e JOIN item i ON i.id = e.item_id AND i.workspace_id = e.workspace_id"
                                + " WHERE e.workspace_id = ? AND i.kind = ? AND e.name = 'opened'",
                        String.class,
                        workspace,
                        change))
                .isEqualTo("ARRIVED_LATE");
    }
}
